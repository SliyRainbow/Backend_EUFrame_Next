package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.time.Instant;
import java.util.List;

/**
 * 面向查看者的入口（suggestions / search / findByAuthor / findFavorites）都带
 * {@code viewerRating}；{@link #findOwned} 是作者自查，不做分级过滤。
 */
public interface ContentSearchReader {
    List<String> suggestions(String keyword, int size, ContentRating viewerRating);

    Page<SearchRow> search(String keyword, ArticleType type, Pageable pageable, boolean popularFirst, ContentRating viewerRating);

    Page<SearchRow> findByAuthor(long authorId, ArticleType type, Pageable pageable, ContentRating viewerRating);

    Page<SearchRow> findOwned(long ownerId, ArticleType type, Pageable pageable);

    Page<SearchRow> findFavorites(long ownerId, Long viewerId, Pageable pageable, ContentRating viewerRating);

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
            Instant updatedAt
    ) {
        public SearchRow { tags = List.copyOf(tags); }
    }
}
