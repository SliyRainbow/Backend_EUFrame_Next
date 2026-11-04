package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.common.exception.BusinessException;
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
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.cache.annotation.Cacheable;

import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Instant;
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
    /** 按发布时间的游标。版本 1 还带着已下线的「按累计播放」排序的字段，这类旧游标一律当作无效。 */
    private static final String CURSOR_VERSION = "2";
    /** 热度排序的游标带排序键与种子，格式与按时间的不同，单独一个版本号。 */
    private static final String TRENDING_CURSOR_VERSION = "t1";

    private final ContentFeedReader reader;
    private final MediaAssetReader assets;
    private final MediaDeliveryPort delivery;
    private final TaxonomyCatalogPort taxonomyCatalog;
    private final Optional<ArticleAuthorPort> authors;

    public ContentFeedQueryService(
            ContentFeedReader reader,
            MediaAssetReader assets,
            MediaDeliveryPort delivery,
            TaxonomyCatalogPort taxonomyCatalog,
            Optional<ArticleAuthorPort> authors
    ) {
        this.reader = reader;
        this.assets = assets;
        this.delivery = delivery;
        this.taxonomyCatalog = taxonomyCatalog;
        this.authors = authors;
    }

    /**
     * 缓存键必须含查看者分级（{@code cacheKey} 的第四段）。这是安全约束而非优化细节：
     * 键里没有分级时，一个持 ADULT 通行证的用户先访问会把含成人内容的首页预热进缓存，
     * 随后的游客将直接命中同一个键拿到这份数据——门禁在缓存层被绕过。
     *
     * <p>只缓存第一页；「换一换」（带种子）每次都是新的顺序，也不缓存。</p>
     */
    @Override
    @Transactional(readOnly = true)
    @Cacheable(
            cacheNames = "content-feed",
            key = "T(com.eypasoft.euframe.content.application.query.ContentFeedQueryService).cacheKey(#type, #sort, #size, #viewerRating, #category)",
            condition = "(#cursor == null || #cursor.isBlank()) && #seed == null",
            sync = true
    )
    public ContentFeedView.Page getFeed(
            String type, String sort, String cursor, int size, ContentRating viewerRating, String category, Long seed
    ) {
        ArticleType articleType = normalizeType(type);
        ContentFeedReader.FeedSort feedSort = normalizeSort(sort);
        if (seed != null && feedSort != ContentFeedReader.FeedSort.TRENDING) {
            throw new BusinessException("只有热度排序支持换一换");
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
        Anchor anchor = feedSort == ContentFeedReader.FeedSort.TRENDING
                ? decodeTrendingCursor(cursor, articleType, normalizedCategory, seed)
                : new Anchor(decodeCursor(cursor, articleType, normalizedCategory), null);
        List<ContentFeedReader.FeedRow> fetched = reader.read(
                new ContentFeedReader.FeedRequest(
                        articleType, feedSort, anchor.cursor(), pageSize + 1, effective(viewerRating), termIds, List.of(),
                        anchor.seed()
                )
        );
        boolean hasMore = fetched.size() > pageSize;
        List<ContentFeedReader.FeedRow> rows = fetched.subList(0, Math.min(pageSize, fetched.size()));
        String nextCursor = !hasMore || rows.isEmpty() ? null
                : feedSort == ContentFeedReader.FeedSort.TRENDING
                ? encodeTrendingCursor(articleType, normalizedCategory, anchor.seed(), rows.getLast())
                : encodeCursor(articleType, normalizedCategory, rows.getLast());
        return new ContentFeedView.Page(toItems(rows), nextCursor, hasMore, pageSize);
    }

    /**
     * 关注动态的作品一侧。不进缓存：结果随查看者关注的人而变，按人缓存命中率低，
     * 而且刚关注、刚取关的人必须立刻反映出来。
     */
    @Override
    @Transactional(readOnly = true)
    public List<ContentFeedView.Item> listPublishedBy(
            Collection<Long> authorIds, TimelineBound before, int limit, ContentRating viewerRating
    ) {
        if (authorIds == null || authorIds.isEmpty() || limit <= 0) return List.of();
        // LATEST 游标本身就是 (published_at, id) 的 keyset，上界原样换算过去
        ContentFeedReader.FeedCursor anchor = before == null
                ? null : ContentFeedReader.FeedCursor.latest(before.at(), before.idBelow());
        return toItems(reader.read(new ContentFeedReader.FeedRequest(
                null, ContentFeedReader.FeedSort.LATEST, anchor, Math.min(limit, MAX_LIMIT),
                effective(viewerRating), List.of(), List.copyOf(authorIds)
        )));
    }

    /** 不进缓存：id 组合因人而异（推荐、浏览历史），命中率接近零。 */
    @Override
    @Transactional(readOnly = true)
    public List<ContentFeedView.Item> listVisible(List<Long> articleIds, ContentRating viewerRating) {
        if (articleIds == null || articleIds.isEmpty()) return List.of();
        List<Long> requested = articleIds.stream().filter(Objects::nonNull).distinct().limit(MAX_IDS).toList();
        Map<Long, ContentFeedReader.FeedRow> visible = new HashMap<>();
        reader.readByIds(requested, effective(viewerRating)).forEach(row -> visible.put(row.id(), row));
        return toItems(requested.stream().map(visible::get).filter(Objects::nonNull).toList());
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
                row.publishedAt(), row.tags(), preview(row.preview(), coverView)
        );
    }

    private ContentFeedView.PreviewView preview(
            ContentFeedReader.PreviewData preview,
            ContentFeedView.CoverView cover
    ) {
        return switch (preview) {
            case ContentFeedReader.VideoData video -> new ContentFeedView.VideoPreview("VIDEO", video.durationMs());
            case ContentFeedReader.MusicData music -> new ContentFeedView.MusicPreview(
                    "MUSIC", text(music.artist()), text(music.album()), music.durationMs()
            );
            case ContentFeedReader.LiteratureData literature -> new ContentFeedView.LiteraturePreview(
                    "LITERATURE", literature.wordCount(), literature.readingMinutes()
            );
            case ContentFeedReader.GalleryData gallery -> new ContentFeedView.GalleryPreview(
                    "GALLERY", text(gallery.layoutStyle()), aspectRatio(cover)
            );
            case ContentFeedReader.GameData game -> new ContentFeedView.GamePreview("GAME", text(game.engine()));
        };
    }

    private static String aspectRatio(ContentFeedView.CoverView cover) {
        if (cover == null || cover.width() == null || cover.height() == null) return "16:9";
        double ratio = cover.width() / (double) cover.height();
        if (ratio < 1.05d) return "1:1";
        if (ratio < 1.45d) return "4:5";
        return "16:9";
    }

    private static String text(String value) {
        return value == null ? "" : value.trim();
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

    /** 按发布时间的游标：2|类型|分类|发布时刻毫秒|id。 */
    private static String encodeCursor(ArticleType type, String category, ContentFeedReader.FeedRow row) {
        String payload = String.join("|", CURSOR_VERSION, type == null ? "ALL" : type.name(),
                category == null ? "none" : category,
                Long.toString(row.publishedAt().toEpochMilli()), Long.toString(row.id()));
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
            Instant publishedAt = Instant.ofEpochMilli(Long.parseLong(parts[3]));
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
    private record Anchor(ContentFeedReader.FeedCursor cursor, Long seed) { }

    /**
     * 热度游标：t1|类型|分类|排序键|种子|id。种子跟着游标走——前端翻页只带游标，
     * 服务端据此接着同一个打乱顺序往下给；第一页的种子来自请求参数。
     */
    private static String encodeTrendingCursor(ArticleType type, String category, Long seed, ContentFeedReader.FeedRow row) {
        String payload = String.join("|", TRENDING_CURSOR_VERSION, type == null ? "ALL" : type.name(),
                category == null ? "none" : category, Double.toString(row.rankKey()),
                seed == null ? "none" : Long.toString(seed), Long.toString(row.id()));
        return Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(StandardCharsets.UTF_8));
    }

    private static Anchor decodeTrendingCursor(String cursor, ArticleType type, String category, Long requestedSeed) {
        if (cursor == null || cursor.isBlank()) return new Anchor(null, requestedSeed);
        try {
            String payload = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
            String[] parts = payload.split("\\|", -1);
            if (parts.length != 6 || !TRENDING_CURSOR_VERSION.equals(parts[0])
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
            return new Anchor(ContentFeedReader.FeedCursor.trending(rankKey, id), seed);
        } catch (BusinessException exception) {
            throw exception;
        } catch (IllegalArgumentException exception) {
            throw new BusinessException("内容游标无效");
        }
    }
}
