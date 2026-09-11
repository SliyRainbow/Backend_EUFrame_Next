package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.port.in.GetContentFeedUseCase;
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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Service
public class ContentFeedQueryService implements GetContentFeedUseCase {
    private static final int DEFAULT_SIZE = 20;
    private static final int MAX_SIZE = 50;
    private static final String CURSOR_VERSION = "1";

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
     */
    @Override
    @Transactional(readOnly = true)
    @Cacheable(
            cacheNames = "content-feed",
            key = "T(com.eypasoft.euframe.content.application.query.ContentFeedQueryService).cacheKey(#type, #sort, #size, #viewerRating, #category)",
            condition = "#cursor == null || #cursor.isBlank()",
            sync = true
    )
    public ContentFeedView.Page getFeed(
            String type, String sort, String cursor, int size, ContentRating viewerRating, String category
    ) {
        ArticleType articleType = normalizeType(type);
        ContentFeedReader.FeedSort feedSort = normalizeSort(sort);
        int pageSize = size < 1 ? DEFAULT_SIZE : Math.min(size, MAX_SIZE);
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
        ContentFeedReader.FeedCursor anchor = decodeCursor(cursor, articleType, feedSort, normalizedCategory);
        List<ContentFeedReader.FeedRow> fetched = reader.read(
                new ContentFeedReader.FeedRequest(
                        articleType, feedSort, anchor, pageSize + 1, effective(viewerRating), termIds
                )
        );
        boolean hasMore = fetched.size() > pageSize;
        List<ContentFeedReader.FeedRow> rows = fetched.subList(0, Math.min(pageSize, fetched.size()));

        Set<Long> authorIds = new LinkedHashSet<>();
        Set<Long> assetIds = new LinkedHashSet<>();
        rows.forEach(row -> {
            authorIds.add(row.authorId());
            if (row.coverAssetId() != null) assetIds.add(row.coverAssetId());
        });
        Map<Long, ArticleAuthorPort.AuthorSummary> authorDirectory = authors
                .map(port -> port.findByIds(authorIds)).orElseGet(Map::of);
        Map<Long, MediaAsset> coverAssets = assets.findAllById(assetIds);
        List<ContentFeedView.Item> items = rows.stream()
                .map(row -> item(row, authorDirectory, coverAssets))
                .toList();
        String nextCursor = hasMore && !rows.isEmpty()
                ? encodeCursor(articleType, feedSort, normalizedCategory, rows.getLast()) : null;
        return new ContentFeedView.Page(items, nextCursor, hasMore, pageSize);
    }

    public static String cacheKey(String type, String sort, int size, ContentRating viewerRating, String category) {
        String normalizedType = type == null || type.isBlank() ? "all" : type.trim().toLowerCase(Locale.ROOT);
        String normalizedSort = sort == null || sort.isBlank() ? "latest" : sort.trim().toLowerCase(Locale.ROOT);
        int normalizedSize = size < 1 ? DEFAULT_SIZE : Math.min(size, MAX_SIZE);
        String normalizedCategory = category == null || category.isBlank()
                ? "all" : category.trim().toLowerCase(Locale.ROOT);
        return normalizedType + ':' + normalizedSort + ':' + normalizedSize + ':'
                + effective(viewerRating).name() + ':' + normalizedCategory;
    }

    /** 上限缺失按最严处理，与读取器的兜底方向一致。 */
    private static ContentRating effective(ContentRating viewerRating) {
        return viewerRating == null ? ContentRating.GENERAL : viewerRating;
    }

    private ContentFeedView.Item item(
            ContentFeedReader.FeedRow row,
            Map<Long, ArticleAuthorPort.AuthorSummary> authorDirectory,
            Map<Long, MediaAsset> coverAssets
    ) {
        ArticleAuthorPort.AuthorSummary author = authorDirectory.get(row.authorId());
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
        if ("popular".equalsIgnoreCase(value) || "hot".equalsIgnoreCase(value)) {
            return ContentFeedReader.FeedSort.POPULAR;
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

    private static String encodeCursor(
            ArticleType type,
            ContentFeedReader.FeedSort sort,
            String category,
            ContentFeedReader.FeedRow row
    ) {
        String payload = String.join("|", CURSOR_VERSION, sort.name(), type == null ? "ALL" : type.name(),
                category == null ? "none" : category,
                Long.toString(row.publishedAt().toEpochMilli()), Long.toString(row.viewCount()), Long.toString(row.id()));
        return Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(StandardCharsets.UTF_8));
    }

    private static ContentFeedReader.FeedCursor decodeCursor(
            String cursor,
            ArticleType type,
            ContentFeedReader.FeedSort sort,
            String category
    ) {
        if (cursor == null || cursor.isBlank()) return null;
        try {
            String payload = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
            String[] parts = payload.split("\\|", -1);
            String expectedType = type == null ? "ALL" : type.name();
            String expectedCategory = category == null ? "none" : category;
            if (parts.length != 7 || !CURSOR_VERSION.equals(parts[0])
                    || !sort.name().equals(parts[1]) || !expectedType.equals(parts[2])
                    || !expectedCategory.equals(parts[3])) {
                throw new BusinessException("内容游标与当前查询不匹配");
            }
            Instant publishedAt = Instant.ofEpochMilli(Long.parseLong(parts[4]));
            long views = Long.parseLong(parts[5]);
            long id = Long.parseLong(parts[6]);
            if (views < 0 || id <= 0) throw new BusinessException("内容游标无效");
            return new ContentFeedReader.FeedCursor(publishedAt, views, id);
        } catch (BusinessException exception) {
            throw exception;
        } catch (IllegalArgumentException | DateTimeException exception) {
            throw new BusinessException("内容游标无效");
        }
    }
}
