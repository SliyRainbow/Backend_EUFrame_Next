package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.common.model.AuthorSummary;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

public interface ArticleAuthorPort {
    Optional<AuthorSummary> findById(long authorId);

    Map<Long, AuthorSummary> findByIds(Set<Long> authorIds);
}
