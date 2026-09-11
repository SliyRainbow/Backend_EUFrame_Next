package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.content.domain.model.ContentArticle;

import java.util.Optional;

public interface ContentArticleReader {
    Optional<ContentArticle> findById(long articleId);
}
