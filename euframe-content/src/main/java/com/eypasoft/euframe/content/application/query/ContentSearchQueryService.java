package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.content.api.query.AuthorWorkSort;
import com.eypasoft.euframe.content.api.query.ContentSearchCriteria;
import com.eypasoft.euframe.content.api.query.ContentSearchView;

import com.eypasoft.euframe.content.api.query.ContentFeedView;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.AuthorSummary;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageSizePolicy;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.content.api.SearchContentUseCase;
import com.eypasoft.euframe.content.application.port.out.ArticleAuthorPort;
import com.eypasoft.euframe.content.application.port.out.ContentSearchReader;
import com.eypasoft.euframe.content.application.port.out.MediaAssetReader;
import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.content.domain.model.MediaAsset;
import com.eypasoft.euframe.content.api.model.MediaAssetStatus;
import com.eypasoft.euframe.content.api.model.MediaKind;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 作品检索查询应用服务。
 *
 * <p>在线全文检索方法（{@link #suggestions}、{@link #overview}、{@link #search}、{@link #byTag}）不包裹外层数据库事务，
 * 确保第一阶段调用外部搜索引擎（Meilisearch）网络期间绝不占用 HikariCP 数据库连接池；第二阶段按主键批量回填直接走短连接查询。</p>
 */
@Service
public class ContentSearchQueryService implements SearchContentUseCase {

    static final int CANONICAL_TRENDING_TAG_LIMIT = 20;
    static final Duration TRENDING_TAG_CACHE_TTL = Duration.ofSeconds(60);

    private final ContentSearchReader reader;
    private final MediaAssetReader assets;
    private final MediaDeliveryPort delivery;
    /** 未装配用户目录时，搜索结果保留作品信息，作者资料按缺省值返回。 */
    private final Optional<ArticleAuthorPort> authors;
    private final RuntimeSettingsProvider runtimeSettings;
    private final Clock clock;
    private final ConcurrentHashMap<TrendingTagCacheKey, CachedTrendingTags> trendingTagCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<TrendingTagCacheKey, Object> trendingTagRefreshLocks = new ConcurrentHashMap<>();

    public ContentSearchQueryService(
            ContentSearchReader reader,
            MediaAssetReader assets,
            MediaDeliveryPort delivery,
            Optional<ArticleAuthorPort> authors
    ) {
        this(reader, assets, delivery, authors, RuntimeSettingsProvider.DEFAULTS, Clock.systemUTC());
    }

    @Autowired
    public ContentSearchQueryService(
            ContentSearchReader reader,
            MediaAssetReader assets,
            MediaDeliveryPort delivery,
            Optional<ArticleAuthorPort> authors,
            RuntimeSettingsProvider runtimeSettings
    ) {
        this(reader, assets, delivery, authors, runtimeSettings, Clock.systemUTC());
    }

    ContentSearchQueryService(
            ContentSearchReader reader,
            MediaAssetReader assets,
            MediaDeliveryPort delivery,
            Optional<ArticleAuthorPort> authors,
            RuntimeSettingsProvider runtimeSettings,
            Clock clock
    ) {
        this.reader = reader;
        this.assets = assets;
        this.delivery = delivery;
        this.authors = authors;
        this.runtimeSettings = runtimeSettings == null ? RuntimeSettingsProvider.DEFAULTS : runtimeSettings;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    @Override
    public List<String> suggestions(String keyword, int size, ContentRating viewerRating) {
        if (keyword == null || keyword.isBlank()) return List.of();
        return reader.suggestions(keyword.trim(), Math.max(1, Math.min(size, 20)), viewerRating);
    }

    @Override
    public List<ContentSearchView.TrendingTag> trendingTags(int limit, ContentRating viewerRating) {
        if (limit <= 0) return List.of();
        int bounded = Math.min(limit, CANONICAL_TRENDING_TAG_LIMIT);
        ContentRating effective = viewerRating == null ? ContentRating.GENERAL : viewerRating;
        String enabledContentMask = RuntimeSettingsProvider.FeatureModules.of(runtimeSettings).contentMask();
        List<ContentSearchView.TrendingTag> canonical = loadCanonicalTrendingTags(new TrendingTagCacheKey(effective, enabledContentMask));
        return canonical.subList(0, Math.min(bounded, canonical.size()));
    }

    private List<ContentSearchView.TrendingTag> loadCanonicalTrendingTags(TrendingTagCacheKey key) {
        Instant now = clock.instant();
        CachedTrendingTags cached = trendingTagCache.get(key);
        if (cached != null && cached.isFresh(now)) {
            return cached.items();
        }
        Object lock = trendingTagRefreshLocks.computeIfAbsent(key, ignored -> new Object());
        synchronized (lock) {
            now = clock.instant();
            cached = trendingTagCache.get(key);
            if (cached != null && cached.isFresh(now)) {
                return cached.items();
            }
            List<ContentSearchReader.TrendingTagRow> rows = reader.trendingTags(CANONICAL_TRENDING_TAG_LIMIT, key.rating());
            List<ContentSearchView.TrendingTag> loaded = rows == null ? List.of() : rows.stream()
                    .map(row -> new ContentSearchView.TrendingTag(row.tagId(), row.name(), row.articleCount(), row.score()))
                    .toList();
            trendingTagCache.put(key, new CachedTrendingTags(loaded, clock.instant().plus(TRENDING_TAG_CACHE_TTL)));
            return loaded;
        }
    }

    private record TrendingTagCacheKey(ContentRating rating, String enabledContentMask) {
    }

    private record CachedTrendingTags(List<ContentSearchView.TrendingTag> items, Instant expiresAt) {
        private boolean isFresh(Instant now) {
            return now.isBefore(expiresAt);
        }
    }

    @Override
    public Map<ArticleType, PageResult<ContentSearchView.Item>> overview(String keyword, int size, ContentRating viewerRating) {
        int pageSize = PageSizePolicy.PUBLIC.resolve(size);
        if (keyword == null || keyword.isBlank()) return Map.of();
        var grouped = reader.overview(keyword.trim(), pageSize, viewerRating);
        var ids = new LinkedHashSet<Long>();
        var authorIds = new LinkedHashSet<Long>();
        // 跨全部作品类型分组统一收集媒体资产 ID 与作者 ID 并执行单次批量查询，避免按分组重复发起往返读取。
        grouped.values().forEach(page -> page.content().forEach(row -> {
            if (row.coverAssetId() != null) ids.add(row.coverAssetId());
            ContentCardPreview.collectAssetIds(row.preview(), ids);
            authorIds.add(row.authorId());
        }));
        var covers = assets.findAllById(ids);
        var authorDirectory = authorDirectory(authorIds);
        var result = new EnumMap<ArticleType, PageResult<ContentSearchView.Item>>(ArticleType.class);
        grouped.forEach((type, page) -> result.put(type, page.map(row -> toView(row, covers, authorDirectory))));
        return Map.copyOf(result);
    }

    @Override
    public PageResult<ContentSearchView.Item> search(
            String keyword,
            ArticleType type,
            int page,
            int size,
            boolean popularFirst,
            ContentRating viewerRating
    ) {
        PageWindow window = pageRequest(page, size);
        if (keyword == null || keyword.isBlank()) return PageResult.empty(window.number(), window.size());
        PageResult<ContentSearchReader.SearchRow> rows = reader.search(
                keyword.trim(), type, window, popularFirst, viewerRating
        );
        return map(rows);
    }

    @Override
    public PageResult<ContentSearchView.Item> search(
            ContentSearchCriteria criteria,
            int page,
            int size,
            ContentRating viewerRating
    ) {
        PageWindow window = pageRequest(page, size);
        if (criteria == null || criteria.isEmpty()) return PageResult.empty(window.number(), window.size());
        PageResult<ContentSearchReader.SearchRow> rows = reader.search(criteria, window, viewerRating);
        return map(rows);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<ContentSearchView.Item> byAuthor(
            long authorId, ArticleType type, AuthorWorkSort sort, String keyword, int page, int size, ContentRating viewerRating
    ) {
        PageWindow pageable = pageRequest(page, size);
        AuthorWorkSort effectiveSort = sort == null ? AuthorWorkSort.LATEST : sort;
        String normalizedKeyword = keyword == null ? null : keyword.trim();
        if (normalizedKeyword != null && normalizedKeyword.isEmpty()) {
            normalizedKeyword = null;
        }
        if (effectiveSort == AuthorWorkSort.LATEST && normalizedKeyword == null) {
            return map(reader.findByAuthor(authorId, type, pageable, viewerRating));
        }
        return map(reader.findByAuthor(authorId, type, effectiveSort, normalizedKeyword, pageable, viewerRating));
    }

    @Override
    public PageResult<ContentSearchView.Item> byTag(String tag, String keyword, ArticleType type, int page, int size, ContentRating viewerRating) {
        if (tag == null || tag.isBlank() || tag.trim().length() > 60) {
            throw new BusinessException(400, "标签名称无效");
        }
        return map(reader.findByTag(tag.trim().toLowerCase(Locale.ROOT), keyword == null ? "" : keyword.trim(),
                type, pageRequest(page, size), viewerRating));
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<ContentSearchView.Item> ownedBy(long ownerId, ArticleType type, int page, int size) {
        return map(reader.findOwned(ownerId, type, pageRequest(page, size)));
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<ContentSearchView.Item> favorites(
            long ownerId, Long viewerId, Long collectionId, ArticleType type, String keyword,
            int page, int size, ContentRating viewerRating
    ) {
        PageWindow pageable = pageRequest(page, size);
        String normalizedKeyword = keyword == null ? null : keyword.trim();
        if (normalizedKeyword != null && normalizedKeyword.isEmpty()) {
            normalizedKeyword = null;
        }
        if (collectionId == null && type == null && normalizedKeyword == null) {
            return map(reader.findFavorites(ownerId, viewerId, pageable, viewerRating));
        }
        if (type == null && normalizedKeyword == null) {
            return map(reader.findFavorites(ownerId, viewerId, collectionId, pageable, viewerRating));
        }
        return map(reader.findFavorites(ownerId, viewerId, collectionId, type, normalizedKeyword, pageable, viewerRating));
    }

    private PageWindow pageRequest(int page, int size) {
        return PageSizePolicy.PUBLIC.fromOneBased(page, size);
    }

    private PageResult<ContentSearchView.Item> map(PageResult<ContentSearchReader.SearchRow> rows) {
        LinkedHashSet<Long> assetIds = new LinkedHashSet<>();
        LinkedHashSet<Long> authorIds = new LinkedHashSet<>();
        rows.content().forEach(row -> {
            if (row.coverAssetId() != null) assetIds.add(row.coverAssetId());
            ContentCardPreview.collectAssetIds(row.preview(), assetIds);
            authorIds.add(row.authorId());
        });
        Map<Long, MediaAsset> covers = assets.findAllById(assetIds);
        Map<Long, AuthorSummary> authorDirectory = authorDirectory(authorIds);
        return rows.map(row -> toView(row, covers, authorDirectory));
    }

    /** 按当前页去重后的作者 ID 集合执行单次批量查询。 */
    private Map<Long, AuthorSummary> authorDirectory(Set<Long> authorIds) {
        return authors.map(port -> port.findByIds(authorIds)).orElseGet(Map::of);
    }

    private ContentSearchView.Item toView(
            ContentSearchReader.SearchRow row,
            Map<Long, MediaAsset> covers,
            Map<Long, AuthorSummary> authorDirectory
    ) {
        MediaAsset cover = row.coverAssetId() == null ? null : covers.get(row.coverAssetId());
        ContentFeedView.CoverView coverView = cover != null && cover.status() == MediaAssetStatus.READY && cover.kind() == MediaKind.IMAGE
                ? new ContentFeedView.CoverView(Long.toString(cover.id()), delivery.publicUrl(cover), cover.width(), cover.height()) : null;
        AuthorSummary author = authorDirectory.get(row.authorId());
        return new ContentSearchView.Item(
                row.id(), row.authorId(),
                author == null ? null : author.displayName(),
                author == null ? null : author.avatarUrl(),
                row.title(), row.summary(), coverView == null ? null : coverView.url(), row.type(), row.status(), row.rating(),
                row.tags(), row.viewCount(), row.likeCount(), row.createdAt(), row.updatedAt(),
                coverView == null ? null : coverView.width(), coverView == null ? null : coverView.height(),
                ContentCardPreview.from(row.preview(), coverView, covers, delivery), row.commentCount(), row.favoriteCount(), row.publishedAt()
        );
    }
}
