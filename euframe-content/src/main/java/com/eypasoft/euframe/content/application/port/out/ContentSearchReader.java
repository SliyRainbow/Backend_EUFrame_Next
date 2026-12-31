package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.common.model.PageWindow;

import com.eypasoft.euframe.common.model.PageResult;

import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ArticleStatus;
import com.eypasoft.euframe.content.api.model.ContentRating;
import com.eypasoft.euframe.content.api.query.AuthorWorkSort;
import com.eypasoft.euframe.content.api.query.ContentSearchCriteria;

import java.time.Instant;
import java.util.List;

/**
 * 面向查看者的入口（suggestions / search / findByAuthor / findFavorites）都带
 * {@code viewerRating}；{@link #findOwned} 是作者自查，不做分级过滤。
 */
public interface ContentSearchReader {
    List<String> suggestions(String keyword, int size, ContentRating viewerRating);

    default List<TrendingTagRow> trendingTags(int limit, ContentRating viewerRating) {
        return List.of();
    }

    java.util.Map<ArticleType, PageResult<SearchRow>> overview(String keyword, int size, ContentRating viewerRating);

    PageResult<SearchRow> search(String keyword, ArticleType type, PageWindow pageable, boolean popularFirst, ContentRating viewerRating);
    PageResult<SearchRow> search(ContentSearchCriteria criteria, PageWindow pageable, ContentRating viewerRating);
    PageResult<SearchRow> findByTag(String tag, String keyword, ArticleType type, PageWindow pageable, ContentRating viewerRating);

    default PageResult<SearchRow> findByAuthor(long authorId, ArticleType type, PageWindow pageable, ContentRating viewerRating) {
        return findByAuthor(authorId, type, AuthorWorkSort.LATEST, null, pageable, viewerRating);
    }

    PageResult<SearchRow> findByAuthor(
            long authorId, ArticleType type, AuthorWorkSort sort, String keyword, PageWindow pageable, ContentRating viewerRating);

    PageResult<SearchRow> findOwned(long ownerId, ArticleType type, PageWindow pageable);

    default PageResult<SearchRow> findFavorites(long ownerId, Long viewerId, PageWindow pageable, ContentRating viewerRating) {
        return findFavorites(ownerId, viewerId, null, null, null, pageable, viewerRating);
    }

    default PageResult<SearchRow> findFavorites(long ownerId, Long viewerId, Long collectionId, PageWindow pageable, ContentRating viewerRating) {
        return findFavorites(ownerId, viewerId, collectionId, null, null, pageable, viewerRating);
    }

    PageResult<SearchRow> findFavorites(
            long ownerId, Long viewerId, Long collectionId, ArticleType type, String keyword, PageWindow pageable, ContentRating viewerRating);

    record TrendingTagRow(long tagId, String name, long articleCount, double score) {
    }

    record SearchRow(
            long id,
            long authorId,
            String title,
            String summary,
            Long coverAssetId,
            ArticleType type,
            ArticleStatus status,
            ContentRating rating,
            List<String> tags,
            long viewCount,
            long likeCount,
            Instant createdAt,
            Instant updatedAt,
            ContentFeedReader.PreviewData preview,
            long commentCount,
            long favoriteCount,
            Instant publishedAt
    ) {
        public SearchRow { tags = List.copyOf(tags); }

        public SearchRow(long id, long authorId, String title, String summary, Long coverAssetId,
                         ArticleType type, ArticleStatus status, ContentRating rating, List<String> tags,
                         long viewCount, long likeCount, Instant createdAt, Instant updatedAt) {
            this(id, authorId, title, summary, coverAssetId, type, status, rating, tags,
                    viewCount, likeCount, createdAt, updatedAt, null, 0, 0, null);
        }
    }
}
