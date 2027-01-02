package com.eypasoft.euframe.engagement.api;

import java.util.Collection;
import java.util.HashSet;
import java.util.Set;

public interface ArticleParticipationQuery {
    boolean hasVisibleComment(long articleId, long userId);

    default Set<Long> commentedArticleIds(Collection<Long> articleIds, long userId) {
        if (articleIds == null || articleIds.isEmpty() || userId <= 0) return Set.of();
        Set<Long> commented = new HashSet<>();
        for (Long articleId : articleIds) {
            if (articleId != null && articleId > 0 && hasVisibleComment(articleId, userId)) {
                commented.add(articleId);
            }
        }
        return Set.copyOf(commented);
    }
}
