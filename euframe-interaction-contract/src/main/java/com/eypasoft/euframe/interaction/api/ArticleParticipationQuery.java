package com.eypasoft.euframe.interaction.api;

public interface ArticleParticipationQuery {
    boolean hasVisibleComment(long articleId, long userId);
}
