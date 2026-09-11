package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.content.domain.model.ContentArticle;

/** Persistence abstraction for the canonical PostgreSQL content model. */
public interface ContentArticleStore extends ContentArticleReader {
    ContentArticle save(ContentArticle article);
}
