package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.common.model.AuthorSummary;
import com.eypasoft.euframe.forum.application.port.in.ForumTopicUseCase.AuthorView;

/** Shared forum author projection; topic and reply services do not depend on one another. */
final class ForumViewMapper {
    private ForumViewMapper() { }

    static AuthorView toAuthor(long authorId, AuthorSummary summary) {
        if (summary == null) {
            return new AuthorView(String.valueOf(authorId), "用户" + authorId, "", null);
        }
        return new AuthorView(String.valueOf(summary.id()), summary.displayName(), summary.avatarUrl(), summary.level());
    }
}
