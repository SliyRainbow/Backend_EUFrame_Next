package com.eypasoft.euframe.engagement.api;

public interface ArticleParticipationQuery {
    boolean hasVisibleComment(long articleId, long userId);
}
