package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import com.eypasoft.euframe.content.domain.model.ContentRating;

import java.time.Instant;
import java.util.List;

public final class ContentSearchView {
    private ContentSearchView() { }

    public record Item(
            long id, long authorId, String title, String summary, String coverUrl,
            ArticleType type, ArticleStatus status, ContentRating rating, List<String> tags, long viewCount,
            long likeCount, Instant createdAt, Instant updatedAt
    ) {
        public Item { tags = List.copyOf(tags); }
    }
}
