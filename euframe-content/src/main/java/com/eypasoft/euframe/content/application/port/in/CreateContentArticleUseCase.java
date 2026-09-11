package com.eypasoft.euframe.content.application.port.in;

import com.eypasoft.euframe.content.application.command.CreateContentArticleCommand;

import java.util.UUID;

public interface CreateContentArticleUseCase {
    CreatedArticle create(UUID requestId, long actorId, CreateContentArticleCommand command);

    record CreatedArticle(String articleId, long version, boolean replayed) { }
}
