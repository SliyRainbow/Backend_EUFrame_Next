package com.eypasoft.euframe.content.application.port.in;

import com.eypasoft.euframe.content.application.query.ContentArticleDetailView;

import java.util.Optional;

public interface GetContentArticleDetailUseCase {
    Optional<ContentArticleDetailView> getPublicDetail(long articleId);

    Optional<ContentArticleDetailView> getEditableDetail(long articleId, long actorId);
}
