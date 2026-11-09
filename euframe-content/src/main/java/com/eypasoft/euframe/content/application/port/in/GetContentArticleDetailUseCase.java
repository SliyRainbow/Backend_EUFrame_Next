package com.eypasoft.euframe.content.application.port.in;

import com.eypasoft.euframe.content.application.query.ContentArticleDetailView;
import com.eypasoft.euframe.content.application.query.EditableContentArticleView;

import java.util.Optional;

public interface GetContentArticleDetailUseCase {
    Optional<ContentArticleDetailView> getPublicDetail(long articleId, Long viewerId);

    default Optional<ContentArticleDetailView> getPublicDetail(long articleId) {
        return getPublicDetail(articleId, null);
    }

    /** 作者自己的作品（任何状态）；不是作者本人时为空 */
    Optional<EditableContentArticleView> getEditableDetail(long articleId, long actorId);
}
