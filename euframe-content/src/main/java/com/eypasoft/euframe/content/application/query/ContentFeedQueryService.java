package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.BusinessClock;
import com.eypasoft.euframe.common.model.AuthorSummary;
import com.eypasoft.euframe.common.model.PageSizePolicy;
import com.eypasoft.euframe.common.model.TimelineBound;
import com.eypasoft.euframe.content.application.port.in.GetContentFeedUseCase;
import com.eypasoft.euframe.content.application.port.in.ListContentByAuthorsUseCase;
import com.eypasoft.euframe.content.application.port.in.ListContentByIdsUseCase;
import com.eypasoft.euframe.content.application.port.out.ArticleAuthorPort;
import com.eypasoft.euframe.content.application.port.out.ContentFeedReader;
import com.eypasoft.euframe.content.application.port.out.MediaAssetReader;
import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort;
import com.eypasoft.euframe.content.application.port.out.TaxonomyCatalogPort;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.content.domain.model.MediaAsset;
import com.eypasoft.euframe.content.domain.model.MediaAssetStatus;
import com.eypasoft.euframe.content.domain.model.MediaKind;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.cache.annotation.Cacheable;

import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Base64;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.springframework.cache.annotation.CacheConfig;

@Service
@CacheConfig(cacheResolver = "revisionCacheResolver")
public class ContentFeedQueryService implements GetContentFeedUseCase, ListContentByAuthorsUseCase, ListContentByIdsUseCase {
    /** 发布时间游标使用完整时间戳；兼容旧版毫秒游标读取。 */
    private static final String CURSOR_VERSION = "3";
    /** 热度排序的游标带排序键与种子，格式与按时间的不同，单独一个版本号。 */
    private static final String TRENDING_CURSOR_VERSION = "t2";

    private final ContentFeedReader reader;
    private final MediaAssetReader assets;
    private final MediaDeliveryPort delivery;
    private final TaxonomyCatalogPort taxonomyCatalog;
    private final Optional<ArticleAuthorPort> authors;
    private final BusinessClock clock;
    private final RuntimeSettingsProvider runtimeSettings;

    public ContentFeedQueryService(
            ContentFeedReader reader,
            MediaAssetReader assets,
            MediaDeliveryPort delivery,
            TaxonomyCatalogPort taxonomyCatalog,
            Optional<ArticleAuthorPort> authors,
            BusinessClock clock
    ) {
        this(reader, assets, delivery, taxonomyCatalog, authors, clock,
                RuntimeSettingsProvider.DEFAULTS);
    }

    @Autowired
    public ContentFeedQueryService(
            ContentFeedReader reader,
            MediaAssetReader assets,
            MediaDeliveryPort delivery,
            TaxonomyCatalogPort taxonomyCatalog,
            Optional<ArticleAuthorPort> authors,
            BusinessClock clock,
            RuntimeSettingsProvider runtimeSettings
    ) {
        this.reader = reader;
        this.assets = assets;
        this.delivery = delivery;
        this.taxonomyCatalog = taxonomyCatalog;
        this.authors = authors;
        this.clock = clock;
        this.runtimeSettings = runtimeSettings == null
                ? RuntimeSettingsProvider.DEFAULTS
                : runtimeSettings;
    }

    @Override
    @Transactional(readOnly = true)
    @Cacheable(
            cacheNames = "content-feed",
            key = "#root.target.feedCacheKey(#type, #sort, #size, #viewerRating, #category)",
            condition = "(#cursor == null || #cursor.isBlank()) && #seed == null",
            sync = true
    )
    public ContentFeedView.Page getFeed(
            String type, String sort, String cursor, int size, ContentRating viewerRating, String category, Long seed
    ) {
        ArticleType articleType = normalizeType(type);
        var modules = RuntimeSettingsProvider.FeatureModules.of(runtimeSettings);
        if (articleType != null && !modules.allowsArticleType(articleType.name())) {
            throw new BusinessException(
                    com.eypasoft.euframe.common.response.ApiBusinessCode.MODULE_DISABLED,
                    "content.module_disabled",
                    "该内容分区暂未开放"
            );
        }
        ContentFeedReader.FeedSort feedSort = normalizeSort(sort);
        if (seed != null && feedSort != ContentFeedReader.FeedSort.TRENDING) {
            throw new BusinessException("只有热度排序支持换一换");
        }
        if (feedSort == ContentFeedReader.FeedSort.CURATED && cursor != null && !cursor.isBlank()) {
            throw new BusinessException("精选排序不支持游标翻页");
        }
        int pageSize = PageSizePolicy.PUBLIC.resolve(size);
        String normalizedCategory = normalizeCategory(category);
        List<Long> termIds = List.of();
        if (normalizedCategory != null) {
            if (articleType == null) {
                // 子分类必须配合具体分区（维度按分区定义）；没有分区时忽略分类而不是跨区乱筛。
                normalizedCategory = null;
            } else {
                termIds = resolveTermIds(articleType, normalizedCategory);
                if (termIds.isEmpty()) {
                    // 指定了分类却匹配不到 active 子分类 → 返回空，而不是误当作不筛选。
                    return new ContentFeedView.Page(List.of(), null, false, pageSize);
                }
            }
        }
        if (feedSort == ContentFeedReader.FeedSort.CURATED) {
            List<ContentFeedReader.FeedRow> curatedRows = reader.read(
                    new ContentFeedReader.FeedRequest(
                            articleType, feedSort, null, pageSize, effective(viewerRating),
                            termIds, List.of(), null, clock.today()
                    )
            );
            return new ContentFeedView.Page(toItems(curatedRows), null, false, pageSize);
        }
        Anchor anchor = feedSort == ContentFeedReader.FeedSort.TRENDING
                ? decodeTrendingCursor(cursor, articleType, normalizedCategory, seed)
                : new Anchor(decodeCursor(cursor, articleType, normalizedCategory), null, null);
        List<ContentFeedReader.FeedRow> fetched = reader.read(
                new ContentFeedReader.FeedRequest(
                        articleType, feedSort, anchor.cursor(), pageSize + 1, effective(viewerRating), termIds, List.of(),
                        anchor.seed(), anchor.rankingDay()
                )
        );
        boolean hasMore = fetched.size() > pageSize;
        List<ContentFeedReader.FeedRow> rows = fetched.subList(0, Math.min(pageSize, fetched.size()));
        String nextCursor = !hasMore || rows.isEmpty() ? null
                : feedSort == ContentFeedReader.FeedSort.TRENDING
                ? encodeTrendingCursor(articleType, normalizedCategory, anchor.seed(), anchor.rankingDay(), rows.getLast())
                : encodeCursor(articleType, normalizedCategory, rows.getLast());
        return new ContentFeedView.Page(toItems(rows), nextCursor, hasMore, pageSize);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ContentFeedView.Item> listPublishedBy(
            Collection<Long> authorIds, TimelineBound before, int limit, ContentRating viewerRating
    ) {
        if (authorIds == null || authorIds.isEmpty() || limit <= 0) return List.of();
        ContentFeedReader.FeedCursor anchor = before == null
                ? null : ContentFeedReader.FeedCursor.latest(before.at(), before.idBelow());
        return toItems(reader.read(new ContentFeedReader.FeedRequest(
                null, ContentFeedReader.FeedSort.LATEST, anchor, Math.min(limit, MAX_LIMIT),
                effective(viewerRating), List.of(), List.copyOf(authorIds)
        )));
    }

    @Override
    @Transactional(readOnly = true)
    public List<ContentFeedView.Item> listVisible(List<Long> articleIds, ContentRating viewerRating) {
        if (articleIds == null || articleIds.isEmpty()) return List.of();
        var modules = RuntimeSettingsProvider.FeatureModules.of(runtimeSettings);
        List<Long> requested = articleIds.stream().filter(Objects::nonNull).distinct().limit(MAX_IDS).toList();
        Map<Long, ContentFeedReader.FeedRow> visible = new HashMap<>();
        reader.readByIds(requested, effective(viewerRating)).forEach(row -> {
            if (modules.allowsArticleType(row.type().name())) {
                visible.put(row.id(), row);
            }
        });
        return toItems(requested.stream().map(visible::get).filter(Objects::nonNull).toList());
    }

    public String feedCacheKey(String type, String sort, int size, ContentRating viewerRating, String category) {
        var modules = RuntimeSettingsProvider.FeatureModules.of(runtimeSettings);
        return cacheKey(type, sort, size, viewerRating, category) + ':' + modules.contentMask();
    }

    public static String cacheKey(String type, String sort, int size, ContentRating viewerRating, String category) {
        String normalizedType = type == null || type.isBlank() ? "all" : type.trim().toLowerCase(Locale.ROOT);
        String normalizedSort = sort == null || sort.isBlank() ? "latest" : sort.trim().toLowerCase(Locale.ROOT);
        int normalizedSize = PageSizePolicy.PUBLIC.resolve(size);
        String normalizedCategory = category == null || category.isBlank()
                ? "all" : category.trim().toLowerCase(Locale.ROOT);
        return normalizedType + ':' + normalizedSort + ':' + normalizedSize + ':'
                + effective(viewerRating).name() + ':' + normalizedCategory;
    }

    /** 上限缺失按最严处理，与读取器的兜底方向一致。 */
    private static ContentRating effective(ContentRating viewerRating) {
        return viewerRating == null ? ContentRating.GENERAL : viewerRating;
    }

    /** 一页里的作者与封面各批量取一次，再逐行装配卡片。 */
    private List<ContentFeedView.Item> toItems(List<ContentFeedReader.FeedRow> rows) {
        if (rows.isEmpty()) return List.of();
        Set<Long> authorIds = new LinkedHashSet<>();
        Set<Long> assetIds = new LinkedHashSet<>();
        rows.forEach(row -> {
            authorIds.add(row.authorId());
            if (row.coverAssetId() != null) assetIds.add(row.coverAssetId());
        });
        Map<Long, AuthorSummary> authorDirectory = authors
                .map(port -> port.findByIds(authorIds)).orElseGet(Map::of);
        Map<Long, MediaAsset> coverAssets = assets.findAllById(assetIds);
        return rows.stream()
                .map(row -> item(row, authorDirectory, coverAssets))
                .toList();
    }

    private ContentFeedView.Item item(
            ContentFeedReader.FeedRow row,
            Map<Long, AuthorSummary> authorDirectory,
            Map<Long, MediaAsset> coverAssets
    ) {
        AuthorSummary author = authorDirectory.get(row.authorId());
        MediaAsset cover = row.coverAssetId() == null ? null : coverAssets.get(row.coverAssetId());
        ContentFeedView.CoverView coverView = cover == null
                || cover.status() != MediaAssetStatus.READY || cover.kind() != MediaKind.IMAGE
                ? null
                : new ContentFeedView.CoverView(
                        Long.toString(cover.id()), delivery.publicUrl(cover), cover.width(), cover.height()
                );
        return new ContentFeedView.Item(
                Long.toString(row.id()), Long.toString(row.authorId()), row.type(), row.title(),
                row.summary() == null ? "" : row.summary(), coverView,
                author == null ? null : new ContentFeedView.AuthorView(
                        Long.toString(author.id()), author.displayName(), author.avatarUrl() == null ? "" : author.avatarUrl()
                ),
                new ContentFeedView.StatisticsView(
                        row.viewCount(), row.likeCount(), row.commentCount(), row.favoriteCount()
                ),
                row.publishedAt(), row.tags(), ContentCardPreview.from(row.preview(), coverView), row.editorRecommendation()
        );
    }


    private static ArticleType normalizeType(String value) {
        if (value == null || value.isBlank() || "all".equalsIgnoreCase(value)) return null;
        String normalized = value.trim().toUpperCase(Locale.ROOT);
        if ("ARTICLE".equals(normalized) || "ARTICLES".equals(normalized)) normalized = "LITERATURE";
        if ("GALLERIES".equals(normalized) || "IMAGE".equals(normalized) || "IMAGES".equals(normalized)) normalized = "GALLERY";
        if ("GAMES".equals(normalized)) normalized = "GAME";
        try {
            return ArticleType.valueOf(normalized);
        } catch (IllegalArgumentException exception) {
            throw new BusinessException("不支持的内容类型");
        }
    }

    private static ContentFeedReader.FeedSort normalizeSort(String value) {
        if (value == null || value.isBlank() || "latest".equalsIgnoreCase(value)) {
            return ContentFeedReader.FeedSort.LATEST;
        }
        if ("trending".equalsIgnoreCase(value)) {
            return ContentFeedReader.FeedSort.TRENDING;
        }
        if ("curated".equalsIgnoreCase(value)) {
            return ContentFeedReader.FeedSort.CURATED;
        }
        throw new BusinessException("不支持的内容排序");
    }

    private static String normalizeCategory(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed.toLowerCase(Locale.ROOT);
    }

    /** 把子分类 key 解析为该分区下匹配的 active 子分类 id 集合（term key 在同 type 下通常唯一）。 */
    private List<Long> resolveTermIds(ArticleType type, String categoryKey) {
        return taxonomyCatalog.findCatalog(type, true).dimensions().stream()
                .flatMap(dimension -> dimension.terms().stream())
                .filter(term -> term.key().equalsIgnoreCase(categoryKey))
                .map(term -> term.id())
                .toList();
    }

    /** 发布时间游标保留完整时间精度，避免同一毫秒内发布的作品在分页时遗漏。 */
    private static String encodeCursor(ArticleType type, String category, ContentFeedReader.FeedRow row) {
        String payload = String.join("|", CURSOR_VERSION, type == null ? "ALL" : type.name(),
                category == null ? "none" : category,
                row.publishedAt().toString(), Long.toString(row.id()));
        return Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(StandardCharsets.UTF_8));
    }

    private static ContentFeedReader.FeedCursor decodeCursor(String cursor, ArticleType type, String category) {
        if (cursor == null || cursor.isBlank()) return null;
        try {
            String payload = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
            String[] parts = payload.split("\\|", -1);
            String expectedType = type == null ? "ALL" : type.name();
            String expectedCategory = category == null ? "none" : category;
            if (parts.length != 5 || !(CURSOR_VERSION.equals(parts[0]) || "2".equals(parts[0]))
                    || !expectedType.equals(parts[1]) || !expectedCategory.equals(parts[2])) {
                throw new BusinessException("内容游标与当前查询不匹配");
            }
            Instant publishedAt = "2".equals(parts[0]) ? Instant.ofEpochMilli(Long.parseLong(parts[3])) : Instant.parse(parts[3]);
            long id = Long.parseLong(parts[4]);
            if (id <= 0) throw new BusinessException("内容游标无效");
            return ContentFeedReader.FeedCursor.latest(publishedAt, id);
        } catch (BusinessException exception) {
            throw exception;
        } catch (IllegalArgumentException | DateTimeException exception) {
            throw new BusinessException("内容游标无效");
        }
    }

    /** 解出来的翻页位置：keyset 锚点，加上「换一换」的种子（没打乱时为 null）。 */
    private record Anchor(ContentFeedReader.FeedCursor cursor, Long seed, LocalDate rankingDay) { }

    /**
     * 热度游标包含类型、分类、排序键、种子、作品 ID 与固定业务日期。前端翻页只需传回游标，
     * 服务端据此接着同一个打乱顺序往下给；第一页的种子来自请求参数。
     */
    private static String encodeTrendingCursor(ArticleType type, String category, Long seed, LocalDate day, ContentFeedReader.FeedRow row) {
        String payload = String.join("|", TRENDING_CURSOR_VERSION, type == null ? "ALL" : type.name(),
                category == null ? "none" : category, Double.toString(row.rankKey()),
                seed == null ? "none" : Long.toString(seed), Long.toString(row.id()), day.toString());
        return Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(StandardCharsets.UTF_8));
    }

    private Anchor decodeTrendingCursor(String cursor, ArticleType type, String category, Long requestedSeed) {
        if (cursor == null || cursor.isBlank()) return new Anchor(null, requestedSeed, clock.today());
        try {
            String payload = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
            String[] parts = payload.split("\\|", -1);
            if (parts.length != 7 || !TRENDING_CURSOR_VERSION.equals(parts[0])
                    || !(type == null ? "ALL" : type.name()).equals(parts[1])
                    || !(category == null ? "none" : category).equals(parts[2])) {
                throw new BusinessException("内容游标与当前查询不匹配");
            }
            double rankKey = Double.parseDouble(parts[3]);
            Long seed = "none".equals(parts[4]) ? null : Long.parseLong(parts[4]);
            long id = Long.parseLong(parts[5]);
            // 请求里再带一个不同的种子：说不清要接着哪个顺序翻，拒绝而不是猜
            if (!Double.isFinite(rankKey) || id <= 0 || (requestedSeed != null && !requestedSeed.equals(seed))) {
                throw new BusinessException("内容游标无效");
            }
            LocalDate day = LocalDate.parse(parts[6]);
            if (day.isAfter(clock.today()) || day.isBefore(clock.today().minusDays(30))) throw new BusinessException("内容游标已过期，请刷新");
            return new Anchor(ContentFeedReader.FeedCursor.trending(rankKey, id), seed, day);
        } catch (BusinessException exception) {
            throw exception;
        } catch (IllegalArgumentException | DateTimeException exception) {
            throw new BusinessException("内容游标无效");
        }
    }
}
