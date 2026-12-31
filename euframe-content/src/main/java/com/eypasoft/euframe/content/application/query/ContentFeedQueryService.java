package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.content.api.query.ContentFeedView;

import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.BusinessClock;
import com.eypasoft.euframe.common.model.AuthorSummary;
import com.eypasoft.euframe.common.model.PageSizePolicy;
import com.eypasoft.euframe.common.model.TimelineBound;
import com.eypasoft.euframe.content.api.GetContentFeedUseCase;
import com.eypasoft.euframe.content.api.ListContentByAuthorsUseCase;
import com.eypasoft.euframe.content.api.ListContentByIdsUseCase;
import com.eypasoft.euframe.content.application.port.out.ArticleAuthorPort;
import com.eypasoft.euframe.content.application.port.out.ContentFeedReader;
import com.eypasoft.euframe.content.application.port.out.MediaAssetReader;
import com.eypasoft.euframe.content.application.port.out.MediaDeliveryPort;
import com.eypasoft.euframe.content.application.port.out.TaxonomyCatalogPort;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.content.domain.model.MediaAsset;
import com.eypasoft.euframe.content.api.model.MediaAssetStatus;
import com.eypasoft.euframe.content.api.model.MediaKind;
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
    /** 发布时间游标协议版本号（保留完整时间戳精度）。 */
    private static final String CURSOR_VERSION = "3";
    /** 热度排序游标协议版本号（包含热度排序键、随机种子、作品 ID、基准业务日期与分带边界）。 */
    private static final String TRENDING_CURSOR_VERSION = "t3";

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
                    com.eypasoft.euframe.common.exception.FailureReason.MODULE_DISABLED,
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
                // 分类维度绑定于具体作品类型，未指定作品类型时忽略子分类参数。
                normalizedCategory = null;
            } else {
                termIds = resolveTermIds(articleType, normalizedCategory);
                if (termIds.isEmpty()) {
                    // 指定分类在当前分区下无匹配的启用词条时直接返回空页，避免退化为无筛选查询。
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

    /** 分级上限缺省时回退至最严格的 {@link ContentRating#GENERAL}，保证访问控制默认收紧。 */
    private static ContentRating effective(ContentRating viewerRating) {
        return viewerRating == null ? ContentRating.GENERAL : viewerRating;
    }

    /** 按页批量加载作者资料、封面与预览媒体资产，避免逐条回表引发 N+1 查询。 */
    private List<ContentFeedView.Item> toItems(List<ContentFeedReader.FeedRow> rows) {
        if (rows.isEmpty()) return List.of();
        Set<Long> authorIds = new LinkedHashSet<>();
        Set<Long> assetIds = new LinkedHashSet<>();
        rows.forEach(row -> {
            authorIds.add(row.authorId());
            if (row.coverAssetId() != null) assetIds.add(row.coverAssetId());
            ContentCardPreview.collectAssetIds(row.preview(), assetIds);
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
                row.publishedAt(), row.tags(), ContentCardPreview.from(row.preview(), coverView, coverAssets, delivery), row.editorRecommendation()
        );
    }


    private static ArticleType normalizeType(String value) {
        if (value == null || value.isBlank() || "all".equalsIgnoreCase(value)) return null;
        String normalized = value.trim().toUpperCase(Locale.ROOT);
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

    /** 把分类 key 解析为该分区下匹配的启用分类 id 集合；命中二级父分类时自动展开包含其下启用的三级细分类。 */
    private List<Long> resolveTermIds(ArticleType type, String categoryKey) {
        var terms = taxonomyCatalog.findCatalog(type, true).terms();
        List<Long> rootMatched = terms.stream()
                .filter(term -> term.key().equalsIgnoreCase(categoryKey))
                .map(term -> term.id())
                .toList();
        if (rootMatched.isEmpty()) return List.of();
        return terms.stream()
                .filter(term -> rootMatched.contains(term.id())
                        || (term.parentId() != null && rootMatched.contains(term.parentId())))
                .map(term -> term.id())
                .distinct()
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
            if (parts.length != 5 || !CURSOR_VERSION.equals(parts[0])
                    || !expectedType.equals(parts[1]) || !expectedCategory.equals(parts[2])) {
                throw new BusinessException("内容游标与当前查询不匹配");
            }
            Instant publishedAt = Instant.parse(parts[3]);
            long id = Long.parseLong(parts[4]);
            if (id <= 0) throw new BusinessException("内容游标无效");
            return ContentFeedReader.FeedCursor.latest(publishedAt, id);
        } catch (BusinessException exception) {
            throw exception;
        } catch (IllegalArgumentException | DateTimeException exception) {
            throw new BusinessException("内容游标无效");
        }
    }

    /** 解码后的分页锚点上下文，包含 keyset 游标、可选随机种子与热度计算基准日期。 */
    private record Anchor(ContentFeedReader.FeedCursor cursor, Long seed, LocalDate rankingDay) { }

    /**
     * 编码热度排序游标：封装作品类型、分类标识、排序键值、随机种子、作品 ID、基准业务日期与分带边界，
     * 使后续分页请求无需重复传递首页随机种子即可沿同一确定性序列继续翻页。
     */
    private static String encodeTrendingCursor(ArticleType type, String category, Long seed, LocalDate day, ContentFeedReader.FeedRow row) {
        String payload = String.join("|", TRENDING_CURSOR_VERSION, type == null ? "ALL" : type.name(),
                category == null ? "none" : category, Double.toString(row.rankKey()),
                seed == null ? "none" : Long.toString(seed), Long.toString(row.id()), day.toString(),
                row.bandStartScore() == null ? "none" : Double.toString(row.bandStartScore()),
                row.bandStartId() == null ? "none" : Long.toString(row.bandStartId()));
        return Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(StandardCharsets.UTF_8));
    }

    private Anchor decodeTrendingCursor(String cursor, ArticleType type, String category, Long requestedSeed) {
        if (cursor == null || cursor.isBlank()) return new Anchor(null, requestedSeed, clock.today());
        try {
            String payload = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
            String[] parts = payload.split("\\|", -1);
            if (parts.length != 9 || !TRENDING_CURSOR_VERSION.equals(parts[0])
                    || !(type == null ? "ALL" : type.name()).equals(parts[1])
                    || !(category == null ? "none" : category).equals(parts[2])) {
                throw new BusinessException("内容游标与当前查询不匹配");
            }
            double rankKey = Double.parseDouble(parts[3]);
            Long seed = "none".equals(parts[4]) ? null : Long.parseLong(parts[4]);
            long id = Long.parseLong(parts[5]);
            // 游标内已固化随机种子，若请求参数携带不一致的种子则视为非法游标并拒绝。
            if (!Double.isFinite(rankKey) || id <= 0 || (requestedSeed != null && !requestedSeed.equals(seed))) {
                throw new BusinessException("内容游标无效");
            }
            LocalDate day = LocalDate.parse(parts[6]);
            if (day.isAfter(clock.today()) || day.isBefore(clock.today().minusDays(30))) throw new BusinessException("内容游标已过期，请刷新");
            Double bandStartScore = "none".equals(parts[7]) ? null : Double.parseDouble(parts[7]);
            Long bandStartId = "none".equals(parts[8]) ? null : Long.parseLong(parts[8]);
            if ((bandStartScore == null) != (bandStartId == null)
                    || (bandStartScore != null && (!Double.isFinite(bandStartScore) || bandStartId <= 0))
                    || (seed == null && bandStartScore != null)) {
                throw new BusinessException("内容游标无效");
            }
            return new Anchor(ContentFeedReader.FeedCursor.trending(rankKey, id, bandStartScore, bandStartId), seed, day);
        } catch (BusinessException exception) {
            throw exception;
        } catch (IllegalArgumentException | DateTimeException exception) {
            throw new BusinessException("内容游标无效");
        }
    }
}
