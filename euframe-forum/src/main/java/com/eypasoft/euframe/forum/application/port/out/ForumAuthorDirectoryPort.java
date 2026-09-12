package com.eypasoft.euframe.forum.application.port.out;

import com.eypasoft.euframe.common.model.AuthorSummary;

import java.util.Map;
import java.util.Set;

/** Read-only identity projection; forum never imports user entities or repositories. */
public interface ForumAuthorDirectoryPort {
    Map<Long, AuthorSummary> findByIds(Set<Long> userIds);
}
