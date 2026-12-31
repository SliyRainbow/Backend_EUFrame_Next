package com.eypasoft.euframe.content.api;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.content.api.query.AuthorWorkSort;
import com.eypasoft.euframe.content.api.query.ContentSearchCriteria;
import com.eypasoft.euframe.content.api.query.ContentSearchView;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.content.api.model.ContentRating;

import java.util.List;

/**
 * 面向查看者的内容检索。凡是「以别人的身份看别人的内容」的入口都带
 * {@code viewerRating}（查看者分级上限，经 {@link GetViewerContentRatingUseCase} 解析）；
 * {@link #ownedBy} 是作者看自己的作品列表，不做分级过滤——作者对自己的内容永远可见。
 */
public interface SearchContentUseCase {
    List<String> suggestions(String keyword, int size, ContentRating viewerRating);

    default List<ContentSearchView.TrendingTag> trendingTags(int limit, ContentRating viewerRating) {
        return List.of();
    }

    java.util.Map<ArticleType, PageResult<ContentSearchView.Item>> overview(String keyword, int size, ContentRating viewerRating);
    /** type 为 null 时，所有文章类型共用排序与分页，并保留查看者可见性过滤。 */
    PageResult<ContentSearchView.Item> search(String keyword, ArticleType type, int page, int size, boolean popularFirst, ContentRating viewerRating);
    PageResult<ContentSearchView.Item> search(ContentSearchCriteria criteria, int page, int size, ContentRating viewerRating);
    PageResult<ContentSearchView.Item> byTag(String tag, String keyword, ArticleType type, int page, int size, ContentRating viewerRating);

    default PageResult<ContentSearchView.Item> byAuthor(long authorId, ArticleType type, int page, int size, ContentRating viewerRating) {
        return byAuthor(authorId, type, AuthorWorkSort.LATEST, null, page, size, viewerRating);
    }

    PageResult<ContentSearchView.Item> byAuthor(
            long authorId, ArticleType type, AuthorWorkSort sort, String keyword, int page, int size, ContentRating viewerRating);

    PageResult<ContentSearchView.Item> ownedBy(long ownerId, ArticleType type, int page, int size);
    default PageResult<ContentSearchView.Item> favorites(long ownerId, Long viewerId, int page, int size, ContentRating viewerRating) {
        return favorites(ownerId, viewerId, null, null, null, page, size, viewerRating);
    }

    default PageResult<ContentSearchView.Item> favorites(long ownerId, Long viewerId, Long collectionId, int page, int size, ContentRating viewerRating) {
        return favorites(ownerId, viewerId, collectionId, null, null, page, size, viewerRating);
    }

    PageResult<ContentSearchView.Item> favorites(
            long ownerId, Long viewerId, Long collectionId, ArticleType type, String keyword, int page, int size, ContentRating viewerRating);
}
