package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ContentRating;

import java.time.Instant;
import java.util.List;

public interface ContentFeedReader {
    List<FeedRow> read(FeedRequest request);

    enum FeedSort { LATEST, POPULAR }

    /**
     * @param viewerRating 查看者分级上限；读取器只返回不超过它的文章
     * @param termIds       子分类筛选：非空时只返回关联了其中任一子分类的文章；空表示不按分类筛选
     */
    record FeedRequest(
            ArticleType type, FeedSort sort, FeedCursor cursor, int limit,
            ContentRating viewerRating, List<Long> termIds
    ) {
        public FeedRequest {
            termIds = termIds == null ? List.of() : List.copyOf(termIds);
        }
    }
    record FeedCursor(Instant publishedAt, long viewCount, long id) { }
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
            PreviewData preview
    ) {
        public FeedRow { tags = List.copyOf(tags); }
    }

    sealed interface PreviewData permits VideoData, MusicData, LiteratureData, GalleryData, GameData { }
    record VideoData(Long durationMs) implements PreviewData { }
    record MusicData(String artist, String album, Long durationMs) implements PreviewData { }
    record LiteratureData(int wordCount, int readingMinutes) implements PreviewData { }
    record GalleryData(String layoutStyle) implements PreviewData { }
    record GameData(String engine) implements PreviewData { }
}
