package com.eypasoft.euframe.content.application.port.in;

import com.eypasoft.euframe.content.domain.model.ContentArticle;

import java.util.Optional;

/** Public synchronous query boundary for callers outside the content module. */
public interface GetContentArticleUseCase {
    Optional<ContentArticle> getArticle(long articleId);
}
