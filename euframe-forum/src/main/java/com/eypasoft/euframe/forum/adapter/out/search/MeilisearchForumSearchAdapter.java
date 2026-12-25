package com.eypasoft.euframe.forum.adapter.out.search;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.forum.adapter.out.persistence.JdbcForumSearchIndexLoader;
import com.eypasoft.euframe.forum.adapter.out.persistence.JdbcForumSearchIndexLoader.SearchIndexForumTopicProjection;
import com.eypasoft.euframe.forum.adapter.out.persistence.JdbcForumTopicAdapter;
import com.eypasoft.euframe.forum.application.port.out.ForumSearchIndexPort;
import com.eypasoft.euframe.forum.application.port.out.ForumSearchPort;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort.TopicRecord;
import com.eypasoft.euframe.forum.application.query.ForumSearchViewer;
import com.eypasoft.euframe.meilisearch.MeiliIndexSettings;
import com.eypasoft.euframe.meilisearch.MeiliSearchQuery;
import com.eypasoft.euframe.meilisearch.MeiliSearchResult;
import com.eypasoft.euframe.meilisearch.MeilisearchClient;
import com.eypasoft.euframe.meilisearch.MeilisearchException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Collectors;

/**
 * 论坛帖子全文检索适配器（Meilisearch 分词召回 + PostgreSQL 版块/帖子权限终审回填 + 脏队列增量对账 + 蓝绿无损重建）。
 *
 * <p>数据读取统一委托 {@link JdbcForumSearchIndexLoader} 与 {@link JdbcForumTopicAdapter}，本适配器不内嵌关系型 SQL。
 * 对已登录用户额外执行特权版块及受限阅读门槛正文的轻量级命中核查，确保拥有权限的登录/VIP/版主/已回复用户绝不遗漏受限正文命中。</p>
 */
@Component
public class MeilisearchForumSearchAdapter implements ForumSearchPort, ForumSearchIndexPort {
    private static final Logger log = LoggerFactory.getLogger(MeilisearchForumSearchAdapter.class);
    private static final int SYNC_BATCH_SIZE = 200;
    private static final MeiliIndexSettings INDEX_SETTINGS = new MeiliIndexSettings(
            List.of("title", "tags", "boardName", "boardBodyText"),
            List.of("boardAccess"),
            List.of("lastReplyAtEpochMs"),
            List.of("words", "typo", "proximity", "attribute", "sort", "exactness", "lastReplyAtEpochMs:desc"),
            null
    );

    private final JdbcForumTopicAdapter fallback;
    private final JdbcForumSearchIndexLoader indexLoader;
    private final MeilisearchClient meilisearch;

    private final ReentrantLock syncLock = new ReentrantLock();
    private final AtomicBoolean fullRebuildInProgress = new AtomicBoolean(false);
    private final AtomicBoolean settingsApplied = new AtomicBoolean(false);
    private final AtomicBoolean indexReady = new AtomicBoolean(false);
    private final AtomicLong lastSynonymsRevision = new AtomicLong(-1L);
    private final AtomicInteger lastSynonymsSignature = new AtomicInteger(0);

    public MeilisearchForumSearchAdapter(
            JdbcForumTopicAdapter fallback,
            JdbcForumSearchIndexLoader indexLoader,
            Optional<MeilisearchClient> meilisearch
    ) {
        this.fallback = fallback;
        this.indexLoader = indexLoader;
        this.meilisearch = meilisearch.orElse(null);
    }

    @Override
    public SearchSlice search(String keyword, PageWindow window, ForumSearchViewer viewer) {
        ForumSearchViewer current = viewer == null ? ForumSearchViewer.anonymous() : viewer;
        if (meilisearch == null || !meilisearch.isAvailableForQuery() || !indexReady.get()) {
            return searchViaDatabase(keyword, window, current);
        }
        // 已登录用户若命中外部公开索引未收录的帖子级受限正文或特权版主版块，直接走关系库精确合并检索
        if (current.userId() != null && current.userId() > 0
                && indexLoader.hasPrivilegedOrRestrictedBodyMatch(keyword, current)) {
            return searchViaDatabase(keyword, window, current);
        }
        String filter = boardFilter(current);
        int oneBasedPage = Math.toIntExact(Math.min(1_000, window.number() + 1L));
        try {
            MeiliSearchResult result = meilisearch.search(topicIndexUid(),
                    MeiliSearchQuery.ofPage(keyword, filter, null, oneBasedPage, window.size(), List.of("id")));
            List<Long> ids = result.extractLongIds("id");
            if (ids.isEmpty()) {
                return new SearchSlice(List.of(), 0L);
            }
            List<TopicRecord> hydrated = fallback.hydratePublishedForSearch(ids, current);
            int filteredOut = Math.max(0, ids.size() - hydrated.size());
            if (filteredOut > 0) {
                Set<Long> visibleIds = hydrated.stream().map(TopicRecord::id).collect(Collectors.toSet());
                scheduleSelfHealingIfNeeded(ids.stream().filter(id -> !visibleIds.contains(id)).toList());
            }
            long adjustedTotal = Math.max(0L, result.totalHits() - filteredOut);
            long total = (hydrated.isEmpty() && window.offset() == 0) ? 0L : Math.max(hydrated.size(), adjustedTotal);
            return new SearchSlice(hydrated, total);
        } catch (MeilisearchException exception) {
            return searchViaDatabase(keyword, window, current);
        }
    }

    @Override
    public void synchronize(boolean fullRebuild, long synonymRevision, Map<String, List<String>> synonyms) {
        if (meilisearch == null || !meilisearch.isConfigured()) return;
        Map<String, List<String>> safeSynonyms = synonyms == null ? Map.of() : synonyms;
        if (fullRebuild) {
            if (!fullRebuildInProgress.compareAndSet(false, true)) {
                throw new BusinessException(409, "search.reindex_in_progress", "论坛索引全量重建正在执行中，请稍后再试");
            }
            try {
                acquireSyncLockWithTimeout();
                try {
                    runSynchronizationLocked(true, synonymRevision, safeSynonyms);
                } finally {
                    syncLock.unlock();
                }
            } finally {
                fullRebuildInProgress.set(false);
            }
            return;
        }
        acquireSyncLockWithTimeout();
        try {
            runSynchronizationLocked(false, synonymRevision, safeSynonyms);
        } finally {
            syncLock.unlock();
        }
    }

    private void acquireSyncLockWithTimeout() {
        try {
            if (!syncLock.tryLock(30, TimeUnit.SECONDS)) {
                throw new BusinessException(409, "search.reindex_in_progress", "论坛索引同步任务繁忙，请稍后再试");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new BusinessException(409, "search.reindex_in_progress", "论坛索引同步等待已中断，请稍后再试");
        }
    }

    @Override
    public void pollIncrementalSync(long synonymRevision, Map<String, List<String>> synonyms) {
        if (meilisearch == null || !meilisearch.isConfigured()) return;
        if (!syncLock.tryLock()) return;
        try {
            runSynchronizationLocked(false, synonymRevision, synonyms == null ? Map.of() : synonyms);
        } catch (Exception exception) {
            log.warn("Background forum Meilisearch sync skipped due to error: {}", exception.getMessage());
        } finally {
            syncLock.unlock();
        }
    }

    @Override
    public void observeRemoteReadiness() {
        if (indexReady.get() || meilisearch == null || !meilisearch.isConfigured()) return;
        try {
            if (meilisearch.checkHealth() && meilisearch.fetchDocumentCount(topicIndexUid()) > 0L) {
                indexReady.set(true);
            }
        } catch (MeilisearchException ignored) {
            // 远程尚未初始化完成时保持关系型检索兜底
        }
    }

    private void runSynchronizationLocked(boolean fullRebuild, long synonymRevision, Map<String, List<String>> synonyms) {
        String liveUid = topicIndexUid();
        if (fullRebuild) {
            rebuildViaAtomicIndexSwap(liveUid, synonymRevision, synonyms);
            return;
        }

        if (!settingsApplied.get()) {
            requireTaskSucceeded(meilisearch.ensureIndex(liveUid, "id"), Duration.ofSeconds(10), "ensureForumIndex");
            requireTaskSucceeded(meilisearch.updateSettings(liveUid, INDEX_SETTINGS), Duration.ofSeconds(15), "forumSettings");
            settingsApplied.set(true);
        }

        int signature = synonyms.hashCode();
        if (synonymRevision != lastSynonymsRevision.get() || signature != lastSynonymsSignature.get()) {
            requireTaskSucceeded(meilisearch.updateSynonyms(liveUid, synonyms), Duration.ofSeconds(10), "forumSynonyms");
            lastSynonymsRevision.set(synonymRevision);
            lastSynonymsSignature.set(signature);
        }

        boolean needsInitialBootstrap = !indexReady.get() && meilisearch.fetchDocumentCount(liveUid) == 0L;
        if (needsInitialBootstrap) {
            long maxDirtyBeforeBootstrap = indexLoader.currentMaxDirtyRevision();
            populateIndexFromFullScan(liveUid);
            indexLoader.purgeDirtyUpTo(maxDirtyBeforeBootstrap);
            indexReady.set(true);
            return;
        }

        drainDirtyQueue(liveUid);
        indexReady.set(true);
    }

    private void rebuildViaAtomicIndexSwap(String liveUid, long synonymRevision, Map<String, List<String>> synonyms) {
        long maxDirtyBeforeScan = indexLoader.currentMaxDirtyRevision();
        String stagingUid = liveUid + "_rebuild_" + System.currentTimeMillis();
        try {
            requireTaskSucceeded(meilisearch.ensureIndex(liveUid, "id"), Duration.ofSeconds(10), "ensureForumLiveIndex");
            requireTaskSucceeded(meilisearch.ensureIndex(stagingUid, "id"), Duration.ofSeconds(10), "createForumStagingIndex");
            requireTaskSucceeded(meilisearch.updateSettings(stagingUid, INDEX_SETTINGS), Duration.ofSeconds(15), "forumStagingSettings");
            requireTaskSucceeded(meilisearch.updateSynonyms(stagingUid, synonyms), Duration.ofSeconds(10), "forumStagingSynonyms");
            populateIndexFromFullScan(stagingUid);
            requireTaskSucceeded(meilisearch.swapIndexes(liveUid, stagingUid), Duration.ofSeconds(15), "swapForumIndexes");
        } finally {
            long deleteTask = meilisearch.deleteIndex(stagingUid);
            if (deleteTask >= 0) {
                meilisearch.waitForTask(deleteTask, Duration.ofSeconds(10));
            }
        }
        indexLoader.purgeDirtyUpTo(maxDirtyBeforeScan);
        drainDirtyQueue(liveUid);
        settingsApplied.set(true);
        lastSynonymsRevision.set(synonymRevision);
        lastSynonymsSignature.set(synonyms.hashCode());
        indexReady.set(true);
    }

    private void populateIndexFromFullScan(String targetIndexUid) {
        long cursor = 0L;
        List<Long> tasks = new ArrayList<>();
        while (true) {
            List<SearchIndexForumTopicProjection> docs = indexLoader.loadPublicTopicsAfterId(cursor, SYNC_BATCH_SIZE);
            if (docs.isEmpty()) break;
            tasks.add(meilisearch.upsertDocuments(targetIndexUid, "id", docs));
            cursor = docs.getLast().id();
        }
        for (long taskUid : tasks) {
            requireTaskSucceeded(taskUid, Duration.ofSeconds(20), "forumFullScanUpsert");
        }
    }

    private void drainDirtyQueue(String liveUid) {
        while (true) {
            List<JdbcForumSearchIndexLoader.DirtyEntry> claimed = indexLoader.claimDirtyBatch(SYNC_BATCH_SIZE);
            if (claimed.isEmpty()) break;
            JdbcForumSearchIndexLoader.DirtyTopicBatch batch = indexLoader.loadDirtyTopics(claimed);
            long upsertTask = -1L;
            long deleteTask = -1L;
            if (!batch.upserts().isEmpty()) {
                upsertTask = meilisearch.upsertDocuments(liveUid, "id", batch.upserts());
            }
            if (!batch.deleteDocIds().isEmpty()) {
                deleteTask = meilisearch.deleteDocuments(liveUid, batch.deleteDocIds());
            }
            requireTaskSucceeded(upsertTask, Duration.ofSeconds(15), "forumDeltaUpsert");
            requireTaskSucceeded(deleteTask, Duration.ofSeconds(15), "forumDeltaDelete");
            indexLoader.acknowledgeDirtyBatch(claimed);
        }
    }

    private void requireTaskSucceeded(long taskUid, Duration maxWait, String operation) {
        if (taskUid < 0) return;
        if (!meilisearch.waitForTask(taskUid, maxWait)) {
            throw new MeilisearchException("Meilisearch task " + taskUid + " did not succeed during " + operation, 500);
        }
    }

    private void drainDirtyQueueOnly() {
        if (meilisearch == null || !meilisearch.isConfigured() || !indexReady.get()) return;
        if (!syncLock.tryLock()) return;
        try {
            drainDirtyQueue(topicIndexUid());
        } catch (Exception exception) {
            log.warn("Background forum Meilisearch self-healing skipped due to error: {}", exception.getMessage());
        } finally {
            syncLock.unlock();
        }
    }

    private void scheduleSelfHealingIfNeeded(Collection<Long> staleIds) {
        if (staleIds == null || staleIds.isEmpty()) return;
        List<Long> copy = List.copyOf(staleIds);
        Thread.ofVirtual().name("euframe-meili-forum-self-heal").start(() -> {
            try {
                indexLoader.enqueueSelfHealingCleanup(copy);
                drainDirtyQueueOnly();
            } catch (Exception ignored) {
                // 自愈登记失败不影响在线查询响应
            }
        });
    }

    private SearchSlice searchViaDatabase(String keyword, PageWindow window, ForumSearchViewer viewer) {
        long offset = window.offset();
        long total = fallback.countPublishedByKeyword(keyword, viewer);
        List<TopicRecord> rows = fallback.searchPublished(keyword, offset, window.size(), viewer);
        return new SearchSlice(rows, total);
    }

    private static String boardFilter(ForumSearchViewer viewer) {
        if (viewer.moderator()) return null;
        LinkedHashSet<String> allowed = new LinkedHashSet<>();
        allowed.add(MeilisearchClient.quoteFilterLiteral("PUBLIC"));
        if (viewer.userId() != null && viewer.userId() > 0) {
            allowed.add(MeilisearchClient.quoteFilterLiteral("SIGNIN"));
            if (viewer.vip()) {
                allowed.add(MeilisearchClient.quoteFilterLiteral("VIP"));
            }
        }
        return "boardAccess IN [" + String.join(", ", allowed) + "]";
    }

    private String topicIndexUid() {
        return meilisearch.config().indexName("forum_topics");
    }
}
