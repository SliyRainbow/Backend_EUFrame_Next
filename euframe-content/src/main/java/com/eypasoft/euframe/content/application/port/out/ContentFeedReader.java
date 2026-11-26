package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ContentRating;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

public interface ContentFeedReader {
    List<FeedRow> read(FeedRequest request);

    /** 这些 id 里查看者看得到的作品卡片，顺序不保证（由调用方按自己的顺序重排）。 */
    List<FeedRow> readByIds(Collection<Long> articleIds, ContentRating viewerRating);

    /**
     * LATEST 按发布时间；TRENDING 按随时间衰减的互动热度（首页「推荐」的游客版、各频道的「热门」）；
     * CURATED 用于分区顶部 Hero 板块，优先按编辑精选排位返回可见作品，不足位自动按热度补齐。
     */
    enum FeedSort { LATEST, TRENDING, CURATED }

    /**
     * @param viewerRating 查看者分级上限；读取器只返回不超过它的文章
     * @param termIds       子分类筛选：非空时只返回关联了其中任一子分类的文章；空表示不按分类筛选
     * @param authorIds     作者筛选（关注动态）：非空时只返回这些作者的文章，只支持按发布时间排序；空表示不按作者筛选
     * @param seed          「换一换」的随机种子，只配合 TRENDING：在热度前列里按名次加权随机排一遍，
     *                      同一个种子得到同一个顺序（所以能翻页）；null 为不打乱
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

    /** keyset 锚点：LATEST 用 (publishedAt, id)，TRENDING 用 (rankKey, id)；用不到的那一项为 null / 0。 */
    record FeedCursor(Instant publishedAt, double rankKey, long id) {
        public static FeedCursor latest(Instant publishedAt, long id) {
            return new FeedCursor(publishedAt, 0, id);
        }

        public static FeedCursor trending(double rankKey, long id) {
            return new FeedCursor(null, rankKey, id);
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
            /** TRENDING 的排序键（下一页游标要用）；其他排序恒为 0 */
            double rankKey,
            String editorRecommendation
    ) {
        public FeedRow { tags = List.copyOf(tags); }
        public FeedRow(long id, long authorId, ArticleType type, String title, String summary,
                       Long coverAssetId, Instant publishedAt, long viewCount, long likeCount,
                       long commentCount, long favoriteCount, List<String> tags, PreviewData preview,
                       double rankKey) {
            this(id, authorId, type, title, summary, coverAssetId, publishedAt, viewCount, likeCount,
                    commentCount, favoriteCount, tags, preview, rankKey, null);
        }
    }

    sealed interface PreviewData permits VideoData, MusicData, LiteratureData, GalleryData, GameData { }
    record VideoData(Long durationMs) implements PreviewData { }
    record MusicData(String artist, String album, Long durationMs) implements PreviewData { }
    record LiteratureData(int wordCount, int readingMinutes) implements PreviewData { }
    record GalleryData(String layoutStyle) implements PreviewData { }
    record GameData(String engine) implements PreviewData { }
}
