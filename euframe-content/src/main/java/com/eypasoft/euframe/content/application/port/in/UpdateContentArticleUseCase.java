package com.eypasoft.euframe.content.application.port.in;

import com.eypasoft.euframe.content.application.command.CreateContentArticleCommand;

public interface UpdateContentArticleUseCase {

    UpdatedArticle update(long articleId, long actorId, long expectedVersion, CreateContentArticleCommand command);

    record UpdatedArticle(String articleId, long version) { }
}
