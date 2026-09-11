package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.content.application.command.ContentArticleWriteModel;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import com.eypasoft.euframe.content.domain.model.ArticleType;

import java.time.Instant;
import java.util.Optional;

public interface UpdateContentArticlePort {

    Optional<ArticleEditState> findState(long articleId);

    long update(long articleId, long actorId, long expectedVersion, ContentArticleWriteModel model);

    record ArticleEditState(
            long articleId,
            long authorId,
            ArticleType type,
            ArticleStatus status,
            Instant publishedAt,
            long version
    ) { }
}
