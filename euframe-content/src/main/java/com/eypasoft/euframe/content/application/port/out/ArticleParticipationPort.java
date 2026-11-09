package com.eypasoft.euframe.content.application.port.out;

/** An approved, currently visible comment unlocks reply-restricted article content. */
public interface ArticleParticipationPort {
    boolean hasVisibleComment(long articleId, long userId);
}
