package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.content.application.command.ContentArticleWriteModel;

import java.util.UUID;

public interface CreateContentArticlePort {
    CreateResult create(UUID requestId, long actorId, String requestSha256, ContentArticleWriteModel model);

    record CreateResult(long articleId, long version, boolean replayed) { }
}
