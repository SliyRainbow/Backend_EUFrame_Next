package com.eypasoft.euframe.content.adapter.out.search;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.content.adapter.out.persistence.JdbcContentSearchIndexLoader;
import com.eypasoft.euframe.content.adapter.out.persistence.JdbcContentSearchReader;
import com.eypasoft.euframe.content.api.ManageContentSearchIndexUseCase.SynonymSnapshot;
import com.eypasoft.euframe.content.application.port.out.ContentSearchIndexPort;
import com.eypasoft.euframe.content.application.port.out.ContentSearchReader;
import com.eypasoft.euframe.content.application.query.ContentAccessPolicy;
import com.eypasoft.euframe.content.api.query.AuthorWorkSort;
import com.eypasoft.euframe.content.api.query.ContentSearchCriteria;
import com.eypasoft.euframe.content.api.query.ContentSearchEngineStatusView;
import com.eypasoft.euframe.content.api.query.ContentSearchSort;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.meilisearch.MeiliFederatedQuery;
import com.eypasoft.euframe.meilisearch.MeiliIndexSettings;
import com.eypasoft.euframe.meilisearch.MeiliSearchQuery;
import com.eypasoft.euframe.meilisearch.MeiliSearchResult;
import com.eypasoft.euframe.meilisearch.MeilisearchClient;
import com.eypasoft.euframe.meilisearch.MeilisearchException;
import com.eypasoft.euframe.meilisearch.MeilisearchIndexSyncSource;
import com.eypasoft.euframe.meilisearch.MeilisearchIndexSynchronizer;
import com.eypasoft.euframe.meilisearch.MeilisearchIndexSynchronizer.ConflictExceptions;
import com.eypasoft.euframe.meilisearch.MeilisearchIndexSynchronizer.SynonymPayload;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * 作品全文检索主适配器（Meilisearch 召回排序 + PostgreSQL 权限终审回填 + 脏队列增量同步 + 蓝绿无损全量重建）。
 *
 * <p>核心保障：</p>
 * <ul>
 *   <li>在线查询采用页码模式（{@code page} + {@code hitsPerPage}），确保多块长篇小说按 {@code articleId} 精确去重统计；</li>
 *   <li>当 PostgreSQL 终审过滤掉任何不可见主键时，立即修正 {@code totalElements} 防止数量侧信道泄露，并异步写入脏队列触发自愈清理；</li>
 *   <li>增量同步仅消费 {@code system.search_index_dirty} 去重脏队列；全量重建在临时索引完成后通过 {@code /swap-indexes} 原子切换。</li>
 * </ul>
 */
@Component
@Primary
public class MeilisearchContentSearchAdapter implements ContentSearchReader, ContentSearchIndexPort {
    private static final int SYNC_BATCH_SIZE = 200;
    private static final List<ArticleType> OVERVIEW_TYPES = List.of(ArticleType.values());
    private static final MeiliIndexSettings INDEX_SETTINGS = new MeiliIndexSettings(
            List.of("title", "tags", "credits", "summary", "bodyText"),
            List.of("articleType", "contentRating", "tagIds", "publishedAtEpochMs"),
            List.of("likeCount", "publishedAtEpochMs"),
            List.of("words", "typo", "proximity", "attribute", "sort", "exactness", "likeCount:desc"),
            "articleId"
    );

    private final JdbcContentSearchReader fallback;
    private final JdbcContentSearchIndexLoader indexLoader;
    private final ContentAccessPolicy access;
    private final MeilisearchClient meilisearch;
    private final MeilisearchIndexSynchronizer<JdbcContentSearchIndexLoader.DirtyEntry> synchronizer;

    private final AtomicBoolean synonymsDirty = new AtomicBoolean(true);
    private final AtomicReference<Instant> lastSyncedAt = new AtomicReference<>(null);

    public MeilisearchContentSearchAdapter(
            JdbcContentSearchReader fallback,
            JdbcContentSearchIndexLoader indexLoader,
            ContentAccessPolicy access,
            Optional<MeilisearchClient> meilisearch
    ) {
        this.fallback = fallback;
        this.indexLoader = indexLoader;
        this.access = access;
        this.meilisearch = meilisearch.orElse(null);
        this.synchronizer = new MeilisearchIndexSynchronizer<>(
                this.meilisearch,
                new MeilisearchIndexSynchronizer.Config(
                        "articles",
                        "docId",
                        INDEX_SETTINGS,
                        SYNC_BATCH_SIZE,
                        Duration.ofSeconds(25),
                        Duration.ofSeconds(30),
                        new ConflictExceptions(
                                () -> new BusinessException(409, "search.reindex_in_progress", "索引全量重建正在执行中，请稍后再试"),
                                () -> new BusinessException(409, "search.reindex_in_progress", "索引同步任务繁忙，请稍后再试"),
                                () -> new BusinessException(409, "search.reindex_in_progress", "索引同步等待已中断，请稍后再试")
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
                        JdbcContentSearchIndexLoader.FullScanBatch batch =
                                indexLoader.loadPublicBatchAfterId(cursor, batchSize);
                        return new FullScanBatch(batch.documents(), batch.lastArticleId());
                    }

                    @Override
                    public List<JdbcContentSearchIndexLoader.DirtyEntry> claimDirtyBatch(int batchSize) {
                        return indexLoader.claimDirtyBatch(batchSize);
                    }

                    @Override
                    public DirtyDocumentBatch loadDirtyDocuments(List<JdbcContentSearchIndexLoader.DirtyEntry> claimed) {
                        JdbcContentSearchIndexLoader.DirtyArticleBatch batch = indexLoader.loadDirtyArticles(claimed);
                        return new DirtyDocumentBatch(batch.upserts(), batch.deleteDocIds());
                    }

                    @Override
                    public void acknowledgeDirtyBatch(List<JdbcContentSearchIndexLoader.DirtyEntry> claimed) {
                        indexLoader.acknowledgeDirtyBatch(claimed);
                    }

                    @Override
                    public void onSynonymsSynced() {
                        synonymsDirty.set(false);
                    }

                    @Override
                    public void onSyncCompleted() {
                        lastSyncedAt.set(Instant.now());
                    }
                }
        );
    }

    public boolean isMeilisearchActive() {
        return synchronizer.isAvailableForQuery();
    }

    @Override
    public SynonymSnapshot currentSynonyms() {
        return indexLoader.loadSynonymSnapshot();
    }

    @Override
    public List<TrendingTagRow> trendingTags(int limit, ContentRating viewerRating) {
        return fallback.trendingTags(limit, viewerRating);
    }

    @Override
    public Map<ArticleType, PageResult<SearchRow>> overview(String keyword, int size, ContentRating viewerRating) {
        if (!isMeilisearchActive()) {
            return fallback.overview(keyword, size, viewerRating);
        }
        String trimmed = keyword == null ? "" : keyword.trim();
        if (trimmed.isEmpty()) return Map.of();
        List<String> enabledTypes = access.enabledTypes();
        if (enabledTypes.isEmpty()) {
            return emptyOverview(size);
        }
        try {
            String indexUid = articleIndexUid();
            String ratingFilter = ratingFilter(viewerRating);
            List<ArticleType> queriedTypes = new ArrayList<>();
            List<MeiliFederatedQuery> queries = new ArrayList<>();
            for (ArticleType type : OVERVIEW_TYPES) {
                if (!enabledTypes.contains(type.name())) continue;
                queriedTypes.add(type);
                String filter = ratingFilter + " AND articleType = " + MeilisearchClient.quoteFilterLiteral(type.name());
                queries.add(MeiliFederatedQuery.ofFirstPage(indexUid, trimmed, filter, size, List.of("articleId")));
            }
            List<MeiliSearchResult> results = meilisearch.multiSearch(queries);
            if (results.size() != queriedTypes.size()) {
                return fallback.overview(keyword, size, viewerRating);
            }
            LinkedHashSet<Long> allIds = new LinkedHashSet<>();
            Map<ArticleType, List<Long>> idsByType = new EnumMap<>(ArticleType.class);
            Map<ArticleType, Long> totalsByType = new EnumMap<>(ArticleType.class);
            for (int index = 0; index < queriedTypes.size(); index++) {
                ArticleType type = queriedTypes.get(index);
                MeiliSearchResult result = results.get(index);
                List<Long> ids = result.extractLongIds("articleId");
                idsByType.put(type, ids);
                totalsByType.put(type, result.totalHits());
                allIds.addAll(ids);
            }
            Map<Long, SearchRow> hydratedById = indexById(fallback.hydrateByIds(List.copyOf(allIds), viewerRating));
            Set<Long> staleIds = new LinkedHashSet<>();
            Map<ArticleType, PageResult<SearchRow>> overview = new EnumMap<>(ArticleType.class);
            for (ArticleType type : OVERVIEW_TYPES) {
                List<Long> ids = idsByType.getOrDefault(type, List.of());
                List<SearchRow> rows = ids.stream().map(hydratedById::get).filter(Objects::nonNull).toList();
                for (Long id : ids) {
                    if (!hydratedById.containsKey(id)) staleIds.add(id);
                }
                int filteredOut = Math.max(0, ids.size() - rows.size());
                long adjustedTotal = Math.max(0L, totalsByType.getOrDefault(type, 0L) - filteredOut);
                long total = rows.isEmpty() ? 0L : Math.max(rows.size(), adjustedTotal);
                overview.put(type, PageResult.of(rows, new PageWindow(0, size), total));
            }
            scheduleSelfHealingIfNeeded(staleIds);
            return Map.copyOf(overview);
        } catch (MeilisearchException exception) {
            return fallback.overview(keyword, size, viewerRating);
        }
    }

    @Override
    public List<String> suggestions(String keyword, int size, ContentRating viewerRating) {
        if (!isMeilisearchActive()) {
            return fallback.suggestions(keyword, size, viewerRating);
        }
        String trimmed = keyword == null ? "" : keyword.trim();
        if (trimmed.isEmpty()) return List.of();
        String filter = buildContentFilter(null, viewerRating, List.of(), List.of(), null);
        if (filter == null) return List.of();
        try {
            MeiliSearchResult result = meilisearch.search(articleIndexUid(),
                    MeiliSearchQuery.ofPage(trimmed, filter, null, 1, Math.min(size * 2, 30), List.of("articleId", "title")));
            List<Long> ids = result.extractLongIds("articleId");
            if (ids.isEmpty()) return List.of();
            List<SearchRow> visibleRows = fallback.hydrateByIds(ids, viewerRating);
            if (visibleRows.size() < ids.size()) {
                Set<Long> visibleIds = visibleRows.stream().map(SearchRow::id).collect(Collectors.toSet());
                scheduleSelfHealingIfNeeded(ids.stream().filter(id -> !visibleIds.contains(id)).toList());
            }
            LinkedHashSet<String> titles = new LinkedHashSet<>();
            for (SearchRow row : visibleRows) {
                if (row.title() != null && !row.title().isBlank()) {
                    titles.add(row.title());
                    if (titles.size() >= size) break;
                }
            }
            return List.copyOf(titles);
        } catch (MeilisearchException exception) {
            return fallback.suggestions(keyword, size, viewerRating);
        }
    }

    @Override
    public PageResult<SearchRow> search(
            String keyword,
            ArticleType type,
            PageWindow pageable,
            boolean popularFirst,
            ContentRating viewerRating
    ) {
        if (!isMeilisearchActive() || keyword == null || keyword.isBlank()) {
            return fallback.search(keyword, type, pageable, popularFirst, viewerRating);
        }
        ContentSearchSort sort = popularFirst ? ContentSearchSort.POPULAR : ContentSearchSort.RELEVANCE;
        return executeMeilisearchPage(
                keyword.trim(),
                type,
                pageable,
                sort,
                viewerRating,
                List.of(),
                List.of(),
                null,
                () -> fallback.search(keyword, type, pageable, popularFirst, viewerRating)
        );
    }

    @Override
    public PageResult<SearchRow> search(
            ContentSearchCriteria criteria,
            PageWindow pageable,
            ContentRating viewerRating
    ) {
        if (criteria == null || criteria.isEmpty()) {
            return PageResult.empty(pageable.number(), pageable.size());
        }
        if (!isMeilisearchActive()) {
            return fallback.search(criteria, pageable, viewerRating);
        }
        Set<Long> includeTagIds = new LinkedHashSet<>();
        Set<Long> excludeTagIds = new LinkedHashSet<>();
        if (!criteria.tags().isEmpty() || !criteria.excludeTags().isEmpty()) {
            Set<String> allTags = new LinkedHashSet<>(criteria.tags());
            allTags.addAll(criteria.excludeTags());
            Map<String, Long> resolvedTags = fallback.resolveCanonicalTagIds(allTags);
            for (String includeTag : criteria.tags()) {
                Long canonicalId = resolvedTags.get(includeTag);
                if (canonicalId == null) {
                    return PageResult.empty(pageable.number(), pageable.size());
                }
                includeTagIds.add(canonicalId);
            }
            for (String excludeTag : criteria.excludeTags()) {
                Long canonicalId = resolvedTags.get(excludeTag);
                if (canonicalId != null) {
                    excludeTagIds.add(canonicalId);
                }
            }
            if (!Collections.disjoint(includeTagIds, excludeTagIds)) {
                return PageResult.empty(pageable.number(), pageable.size());
            }
        }
        Instant publishedAfter = criteria.publishedAfter(Instant.now());
        return executeMeilisearchPage(
                criteria.keyword(),
                criteria.type(),
                pageable,
                criteria.sort(),
                viewerRating,
                includeTagIds,
                excludeTagIds,
                publishedAfter,
                () -> fallback.search(criteria, pageable, viewerRating)
        );
    }

    @Override
    public PageResult<SearchRow> findByTag(
            String tag,
            String keyword,
            ArticleType type,
            PageWindow pageable,
            ContentRating viewerRating
    ) {
        if (!isMeilisearchActive() || keyword == null || keyword.isBlank()) {
            return fallback.findByTag(tag, keyword, type, pageable, viewerRating);
        }
        Optional<Long> canonicalTagId = fallback.resolveCanonicalTagId(tag);
        if (canonicalTagId.isEmpty()) {
            return PageResult.empty(pageable.number(), pageable.size());
        }
        return executeMeilisearchPage(
                keyword.trim(),
                type,
                pageable,
                ContentSearchSort.RELEVANCE,
                viewerRating,
                List.of(canonicalTagId.get()),
                List.of(),
                null,
                () -> fallback.findByTag(tag, keyword, type, pageable, viewerRating)
        );
    }

    @Override
    public PageResult<SearchRow> findByAuthor(
            long authorId, ArticleType type, AuthorWorkSort sort, String keyword, PageWindow pageable, ContentRating viewerRating
    ) {
        return fallback.findByAuthor(authorId, type, sort, keyword, pageable, viewerRating);
    }

    @Override
    public PageResult<SearchRow> findOwned(long ownerId, ArticleType type, PageWindow pageable) {
        return fallback.findOwned(ownerId, type, pageable);
    }

    @Override
    public PageResult<SearchRow> findFavorites(
            long ownerId, Long viewerId, Long collectionId, ArticleType type, String keyword,
            PageWindow pageable, ContentRating viewerRating
    ) {
        return fallback.findFavorites(ownerId, viewerId, collectionId, type, keyword, pageable, viewerRating);
    }

    @Override
    public ContentSearchEngineStatusView status() {
        SynonymSnapshot dictionary = indexLoader.loadSynonymSnapshot();
        boolean configured = meilisearch != null && meilisearch.isConfigured();
        boolean healthy = configured && meilisearch.checkHealth();
        long docs = 0L;
        if (healthy) {
            try {
                docs = meilisearch.fetchDocumentCount(articleIndexUid());
            } catch (MeilisearchException ignored) {
                healthy = false;
            }
        }
        boolean active = configured && healthy && synchronizer.isIndexReady();
        return new ContentSearchEngineStatusView(
                active ? "MEILISEARCH" : "POSTGRES_FALLBACK",
                configured,
                healthy,
                synchronizer.isIndexReady(),
                docs,
                dictionary.groupCount(),
                lastSyncedAt.get()
        );
    }

    @Override
    public ContentSearchEngineStatusView synchronize(boolean fullRebuild) {
        if (!synchronizer.isConfigured()) {
            indexLoader.loadSynonymSnapshot();
            lastSyncedAt.set(Instant.now());
            return status();
        }
        synchronizer.synchronize(fullRebuild, this::loadSynonymsForSync);
        return status();
    }

    @Override
    public void pollIncrementalSync() {
        synchronizer.pollIncrementalSync(this::loadSynonymsForSync);
    }

    @Override
    public void observeRemoteReadiness() {
        synchronizer.observeRemoteReadiness();
    }

    @Override
    public void onTagSynonymsMutated(Collection<Long> affectedCanonicalTagIds) {
        indexLoader.invalidateSynonymCache();
        synonymsDirty.set(true);
        if (!synchronizer.isIndexReady() || !synchronizer.isConfigured()) return;
        Thread.ofVirtual().name("euframe-meili-synonym-sync").start(this::pollIncrementalSync);
    }

    private SynonymPayload loadSynonymsForSync() {
        SynonymSnapshot dictionary = indexLoader.loadSynonymSnapshot();
        return new SynonymPayload(dictionary.revisionSeq(), dictionary.synonyms(), synonymsDirty.get());
    }

    private PageResult<SearchRow> executeMeilisearchPage(
            String keyword,
            ArticleType type,
            PageWindow pageable,
            ContentSearchSort sort,
            ContentRating viewerRating,
            Collection<Long> includeTagIds,
            Collection<Long> excludeTagIds,
            Instant publishedAfter,
            Supplier<PageResult<SearchRow>> fallbackSupplier
    ) {
        String filter = buildContentFilter(type, viewerRating, includeTagIds, excludeTagIds, publishedAfter);
        if (filter == null) {
            return PageResult.empty(pageable.number(), pageable.size());
        }
        int oneBasedPage = Math.toIntExact(Math.min(1_000, pageable.number() + 1L));
        List<String> meiliSort = resolveMeilisearchSort(sort, keyword);
        try {
            MeiliSearchResult result = meilisearch.search(articleIndexUid(),
                    MeiliSearchQuery.ofPage(keyword, filter, meiliSort, oneBasedPage, pageable.size(), List.of("articleId")));
            List<Long> orderedIds = result.extractLongIds("articleId");
            List<SearchRow> hydrated = fallback.hydrateByIds(orderedIds, viewerRating);
            int filteredOut = Math.max(0, orderedIds.size() - hydrated.size());
            if (filteredOut > 0) {
                Set<Long> visibleIds = hydrated.stream().map(SearchRow::id).collect(Collectors.toSet());
                scheduleSelfHealingIfNeeded(orderedIds.stream().filter(id -> !visibleIds.contains(id)).toList());
            }
            long adjustedTotal = Math.max(0L, result.totalHits() - filteredOut);
            long total = (hydrated.isEmpty() && pageable.offset() == 0) ? 0L : Math.max(hydrated.size(), adjustedTotal);
            return PageResult.of(hydrated, pageable, total);
        } catch (MeilisearchException exception) {
            return fallbackSupplier.get();
        }
    }

    private static List<String> resolveMeilisearchSort(ContentSearchSort sort, String keyword) {
        ContentSearchSort effective = sort == null
                ? ((keyword == null || keyword.isBlank()) ? ContentSearchSort.NEWEST : ContentSearchSort.RELEVANCE)
                : sort;
        return switch (effective) {
            case POPULAR -> List.of("likeCount:desc", "publishedAtEpochMs:desc");
            case NEWEST -> List.of("publishedAtEpochMs:desc");
            case RELEVANCE -> (keyword == null || keyword.isBlank()) ? List.of("publishedAtEpochMs:desc") : null;
        };
    }

    private void scheduleSelfHealingIfNeeded(Collection<Long> staleIds) {
        if (staleIds == null || staleIds.isEmpty()) return;
        List<Long> copy = List.copyOf(staleIds);
        Thread.ofVirtual().name("euframe-meili-self-heal").start(() -> {
            try {
                indexLoader.enqueueSelfHealingCleanup(copy);
                pollIncrementalSync();
            } catch (Exception ignored) {
                // 自愈登记失败不影响当前在线查询响应
            }
        });
    }

    private String buildContentFilter(
            ArticleType requestedType,
            ContentRating viewerRating,
            Collection<Long> includeTagIds,
            Collection<Long> excludeTagIds,
            Instant publishedAfter
    ) {
        List<String> enabled = access.enabledTypes();
        if (enabled.isEmpty()) return null;
        StringBuilder filter = new StringBuilder(ratingFilter(viewerRating));
        if (requestedType != null) {
            if (!enabled.contains(requestedType.name())) return null;
            filter.append(" AND articleType = ").append(MeilisearchClient.quoteFilterLiteral(requestedType.name()));
        } else if (enabled.size() < OVERVIEW_TYPES.size()) {
            String joined = enabled.stream().map(MeilisearchClient::quoteFilterLiteral).collect(Collectors.joining(", "));
            filter.append(" AND articleType IN [").append(joined).append("]");
        }
        if (includeTagIds != null) {
            for (Long tagId : includeTagIds) {
                if (tagId != null) {
                    filter.append(" AND tagIds = ").append(tagId);
                }
            }
        }
        if (excludeTagIds != null) {
            for (Long tagId : excludeTagIds) {
                if (tagId != null) {
                    filter.append(" AND NOT tagIds = ").append(tagId);
                }
            }
        }
        if (publishedAfter != null) {
            filter.append(" AND publishedAtEpochMs >= ").append(publishedAfter.toEpochMilli());
        }
        return filter.toString();
    }

    private static String ratingFilter(ContentRating viewerRating) {
        ContentRating safe = viewerRating == null ? ContentRating.GENERAL : viewerRating;
        String joined = safe.atMostNames().stream()
                .map(MeilisearchClient::quoteFilterLiteral)
                .collect(Collectors.joining(", "));
        return "contentRating IN [" + joined + "]";
    }

    private String articleIndexUid() {
        return synchronizer.liveIndexUid();
    }

    private static Map<Long, SearchRow> indexById(List<SearchRow> rows) {
        Map<Long, SearchRow> byId = new LinkedHashMap<>(rows.size());
        for (SearchRow row : rows) {
            byId.put(row.id(), row);
        }
        return byId;
    }

    private static Map<ArticleType, PageResult<SearchRow>> emptyOverview(int size) {
        Map<ArticleType, PageResult<SearchRow>> empty = new EnumMap<>(ArticleType.class);
        for (ArticleType type : OVERVIEW_TYPES) {
            empty.put(type, PageResult.empty(0, size));
        }
        return Map.copyOf(empty);
    }
}
