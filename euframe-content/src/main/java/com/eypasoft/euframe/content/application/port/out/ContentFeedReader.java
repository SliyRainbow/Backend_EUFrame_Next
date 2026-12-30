package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ContentRating;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

public interface ContentFeedReader {
    List<FeedRow> read(FeedRequest request);

    /**
     * 按作品 ID 集合批量读取对指定分级上限可见的卡片投影；返回顺序不做保证，由调用方按业务顺序重排。
     */
    List<FeedRow> readByIds(Collection<Long> articleIds, ContentRating viewerRating);

    /**
     * 信息流排序策略：
     * <ul>
     *   <li>{@link #LATEST}：按发布时间倒序；</li>
     *   <li>{@link #TRENDING}：按随时间衰减的综合互动热度排序；</li>
     *   <li>{@link #CURATED}：用于分区首屏精选位，优先按编辑精选顺位返回可见作品，不足部分按热度自动补齐。</li>
     * </ul>
     */
    enum FeedSort { LATEST, TRENDING, CURATED }

    /**
     * 信息流分页查询参数。
     *
     * @param viewerRating 查看者内容分级上限，仅返回不超过该分级的作品
     * @param termIds      分类词条筛选列表；非空时仅返回关联任一指定词条的作品，空列表表示不按分类筛选
     * @param authorIds    作者 ID 筛选列表（用于关注动态）；非空时仅支持 {@link FeedSort#LATEST} 排序
     * @param seed         热度加权轮换随机种子，仅配合 {@link FeedSort#TRENDING} 使用；相同种子生成确定性序列以保证游标翻页一致，{@code null} 表示不轮换
     */
    record FeedRequest(
            ArticleType type, FeedSort sort, FeedCursor cursor, int limit,
            ContentRating viewerRating, List<Long> termIds, List<Long> authorIds, Long seed, LocalDate rankingDay
    ) {
        public FeedRequest {
            termIds = termIds == null ? List.of() : List.copyOf(termIds);
            authorIds = authorIds == null ? List.of() : List.copyOf(authorIds);
            if (!authorIds.isEmpty() && sort != FeedSort.LATEST) {
                throw new IllegalArgumentException("按作者筛选只支持按发布时间排序");
            }
            if (seed != null && sort != FeedSort.TRENDING) {
                throw new IllegalArgumentException("只有热度排序可以打乱");
            }
            if (cursor != null && sort == FeedSort.CURATED) {
                throw new IllegalArgumentException("精选排序不支持游标翻页");
            }
        }

        public FeedRequest(ArticleType type, FeedSort sort, FeedCursor cursor, int limit,
                           ContentRating viewerRating, List<Long> termIds, List<Long> authorIds, Long seed) {
            this(type, sort, cursor, limit, viewerRating, termIds, authorIds, seed, null);
        }

        public FeedRequest(ArticleType type, FeedSort sort, FeedCursor cursor, int limit,
                           ContentRating viewerRating, List<Long> termIds, List<Long> authorIds) {
            this(type, sort, cursor, limit, viewerRating, termIds, authorIds, null);
        }
    }

    /**
     * 游标分页锚点：{@link FeedSort#LATEST} 使用 {@code (publishedAt, id)}，
     * {@link FeedSort#TRENDING} 使用 {@code (rankKey, id)}，并在分带轮换时携带当前分带起点 {@code (bandStartScore, bandStartId)}。
     */
    record FeedCursor(Instant publishedAt, double rankKey, long id, Double bandStartScore, Long bandStartId) {
        public FeedCursor(Instant publishedAt, double rankKey, long id) {
            this(publishedAt, rankKey, id, null, null);
        }

        public static FeedCursor latest(Instant publishedAt, long id) {
            return new FeedCursor(publishedAt, 0, id, null, null);
        }

        public static FeedCursor trending(double rankKey, long id) {
            return new FeedCursor(null, rankKey, id, null, null);
        }

        public static FeedCursor trending(double rankKey, long id, Double bandStartScore, Long bandStartId) {
            return new FeedCursor(null, rankKey, id, bandStartScore, bandStartId);
        }
    }
    record FeedRow(
            long id,
            long authorId,
            ArticleType type,
            String title,
            String summary,
            Long coverAssetId,
            Instant publishedAt,
            long viewCount,
            long likeCount,
            long commentCount,
            long favoriteCount,
            List<String> tags,
            PreviewData preview,
            /** {@link FeedSort#TRENDING} 模式下用于编码下一页游标的排序键值；其余排序模式固定为 {@code 0}。 */
            double rankKey,
            String editorRecommendation,
            Double bandStartScore,
            Long bandStartId
    ) {
        public FeedRow { tags = List.copyOf(tags); }
        public FeedRow(long id, long authorId, ArticleType type, String title, String summary,
                       Long coverAssetId, Instant publishedAt, long viewCount, long likeCount,
                       long commentCount, long favoriteCount, List<String> tags, PreviewData preview,
                       double rankKey, String editorRecommendation) {
            this(id, authorId, type, title, summary, coverAssetId, publishedAt, viewCount, likeCount,
                    commentCount, favoriteCount, tags, preview, rankKey, editorRecommendation, null, null);
        }
        public FeedRow(long id, long authorId, ArticleType type, String title, String summary,
                       Long coverAssetId, Instant publishedAt, long viewCount, long likeCount,
                       long commentCount, long favoriteCount, List<String> tags, PreviewData preview,
                       double rankKey) {
            this(id, authorId, type, title, summary, coverAssetId, publishedAt, viewCount, likeCount,
                    commentCount, favoriteCount, tags, preview, rankKey, null, null, null);
        }
    }

    sealed interface PreviewData permits VideoData, MusicData, LiteratureData, GalleryData, GameData { }
    record VideoData(Long durationMs) implements PreviewData { }
    record MusicData(String artist, String album, Long durationMs) implements PreviewData { }
    record LiteratureData(int wordCount, int readingMinutes) implements PreviewData { }
    record GalleryData(String layoutStyle) implements PreviewData { }
    record GameData(String engine, List<String> platforms, List<Long> screenshotAssetIds) implements PreviewData {
        public GameData {
            platforms = platforms == null ? List.of() : List.copyOf(platforms);
            screenshotAssetIds = screenshotAssetIds == null ? List.of() : List.copyOf(screenshotAssetIds);
        }

        public GameData(String engine) {
            this(engine, List.of(), List.of());
        }
    }
}
