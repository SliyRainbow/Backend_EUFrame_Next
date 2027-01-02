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
import com.eypasoft.euframe.meilisearch.MeilisearchIndexSyncSource;
import com.eypasoft.euframe.meilisearch.MeilisearchIndexSynchronizer;
import com.eypasoft.euframe.meilisearch.MeilisearchIndexSynchronizer.ConflictExceptions;
import com.eypasoft.euframe.meilisearch.MeilisearchIndexSynchronizer.SynonymPayload;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 论坛帖子全文检索适配器（Meilisearch 分词召回 + PostgreSQL 版块/帖子权限终审回填 + 脏队列增量对账 + 蓝绿无损重建）。
 *
 * <p>数据读取统一委托 {@link JdbcForumSearchIndexLoader} 与 {@link JdbcForumTopicAdapter}，本适配器不内嵌关系型 SQL。
 * 对已登录用户额外执行特权版块及受限阅读门槛正文的轻量级命中核查，确保拥有权限的登录/VIP/版主/已回复用户绝不遗漏受限正文命中。</p>
 */
@Component
public class MeilisearchForumSearchAdapter implements ForumSearchPort, ForumSearchIndexPort {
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
    private final MeilisearchIndexSynchronizer<JdbcForumSearchIndexLoader.DirtyEntry> synchronizer;

    public MeilisearchForumSearchAdapter(
            JdbcForumTopicAdapter fallback,
            JdbcForumSearchIndexLoader indexLoader,
            Optional<MeilisearchClient> meilisearch
    ) {
        this.fallback = fallback;
        this.indexLoader = indexLoader;
        this.meilisearch = meilisearch.orElse(null);
        this.synchronizer = new MeilisearchIndexSynchronizer<>(
                this.meilisearch,
                new MeilisearchIndexSynchronizer.Config(
                        "forum_topics",
                        "id",
                        INDEX_SETTINGS,
                        SYNC_BATCH_SIZE,
                        Duration.ofSeconds(20),
                        Duration.ofSeconds(30),
                        new ConflictExceptions(
                                () -> new BusinessException(409, "search.reindex_in_progress", "论坛索引全量重建正在执行中，请稍后再试"),
                                () -> new BusinessException(409, "search.reindex_in_progress", "论坛索引同步任务繁忙，请稍后再试"),
                                () -> new BusinessException(409, "search.reindex_in_progress", "论坛索引同步等待已中断，请稍后再试")
                        )
                ),
                new MeilisearchIndexSyncSource<>() {
                    @Override
                    public long currentMaxDirtyRevision() {
                        return indexLoader.currentMaxDirtyRevision();
                    }

                    @Override
                    public void purgeDirtyUpTo(long maxRevisionSeq) {
                        indexLoader.purgeDirtyUpTo(maxRevisionSeq);
                    }

                    @Override
                    public FullScanBatch loadFullScanBatch(long cursor, int batchSize) {
                        List<SearchIndexForumTopicProjection> docs =
                                indexLoader.loadPublicTopicsAfterId(cursor, batchSize);
                        return docs.isEmpty()
                                ? FullScanBatch.empty(cursor)
                                : new FullScanBatch(docs, docs.getLast().id());
                    }

                    @Override
                    public List<JdbcForumSearchIndexLoader.DirtyEntry> claimDirtyBatch(int batchSize) {
                        return indexLoader.claimDirtyBatch(batchSize);
                    }

                    @Override
                    public DirtyDocumentBatch loadDirtyDocuments(List<JdbcForumSearchIndexLoader.DirtyEntry> claimed) {
                        JdbcForumSearchIndexLoader.DirtyTopicBatch batch = indexLoader.loadDirtyTopics(claimed);
                        return new DirtyDocumentBatch(batch.upserts(), batch.deleteDocIds());
                    }

                    @Override
                    public void acknowledgeDirtyBatch(List<JdbcForumSearchIndexLoader.DirtyEntry> claimed) {
                        indexLoader.acknowledgeDirtyBatch(claimed);
                    }
                }
        );
    }

    @Override
    public SearchSlice search(String keyword, PageWindow window, ForumSearchViewer viewer) {
        ForumSearchViewer current = viewer == null ? ForumSearchViewer.anonymous() : viewer;
        if (!synchronizer.isAvailableForQuery()) {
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
        synchronizer.synchronize(fullRebuild, () -> SynonymPayload.of(synonymRevision, synonyms));
    }

    @Override
    public void pollIncrementalSync(long synonymRevision, Map<String, List<String>> synonyms) {
        synchronizer.pollIncrementalSync(() -> SynonymPayload.of(synonymRevision, synonyms));
    }

    @Override
    public void observeRemoteReadiness() {
        synchronizer.observeRemoteReadiness();
    }

    private void scheduleSelfHealingIfNeeded(Collection<Long> staleIds) {
        if (staleIds == null || staleIds.isEmpty()) return;
        List<Long> copy = List.copyOf(staleIds);
        Thread.ofVirtual().name("euframe-meili-forum-self-heal").start(() -> {
            try {
                indexLoader.enqueueSelfHealingCleanup(copy);
                synchronizer.drainDirtyQueueIfReady();
            } catch (Exception ignored) {
                // 自愈登记失败不影响在线查询响应
            }
        });
    }

    private SearchSlice searchViaDatabase(String keyword, PageWindow window, ForumSearchViewer viewer) {
        long offset = window.offset();
        List<TopicRecord> rows = fallback.searchPublished(keyword, offset, window.size(), viewer);
        long total = (rows.size() < window.size() && (offset == 0 || !rows.isEmpty()))
                ? offset + rows.size()
                : fallback.countPublishedByKeyword(keyword, viewer);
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
        return synchronizer.liveIndexUid();
    }
}
