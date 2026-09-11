package com.eypasoft.euframe.content.application.port.out;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

public interface ArticleAuthorPort {
    Optional<AuthorSummary> findById(long authorId);

    default Map<Long, AuthorSummary> findByIds(Set<Long> authorIds) {
        Map<Long, AuthorSummary> result = new LinkedHashMap<>();
        if (authorIds == null) return result;
        for (Long authorId : authorIds) {
            if (authorId == null || authorId <= 0) continue;
            findById(authorId).ifPresent(author -> result.put(author.id(), author));
        }
        return Map.copyOf(result);
    }

    record AuthorSummary(long id, String displayName, String avatarUrl) { }
}
