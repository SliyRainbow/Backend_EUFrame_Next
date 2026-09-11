package com.eypasoft.euframe.interaction.application.port.out;

import java.util.Map;
import java.util.Set;

/** Read-only identity projection; interaction never imports user entities or repositories. */
public interface CommentAuthorDirectoryPort {
    Map<Long, AuthorSummary> findByIds(Set<Long> userIds);

    record AuthorSummary(long id, String displayName, String avatarUrl) { }
}
