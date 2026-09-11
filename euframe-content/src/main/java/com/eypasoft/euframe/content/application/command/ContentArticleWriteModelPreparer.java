package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.content.domain.model.ArticleStatus;

import java.time.Instant;

public interface ContentArticleWriteModelPreparer {

    ContentArticleWriteModel prepareForWrite(
            CreateContentArticleCommand command,
            long actorId,
            ArticleStatus effectiveStatus,
            Instant publishedAt,
            boolean allowExistingChildIds
    );
}
