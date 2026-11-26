package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ArticleVisibility;
import com.eypasoft.euframe.content.domain.model.ContentRating;

import java.util.Optional;

/** 已发布且作者账号正常的作品访问元数据，不加载正文或媒体。 */
public interface ArticleAccessReader {
    Optional<Subject> findPublished(long articleId);
    java.util.Map<Long, Subject> findPublished(java.util.Collection<Long> articleIds);

    record Subject(long authorId, ArticleType type, ArticleVisibility visibility, ContentRating rating) { }
}
