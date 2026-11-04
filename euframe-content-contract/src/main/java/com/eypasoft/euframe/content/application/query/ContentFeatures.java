package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.content.domain.model.ArticleType;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/** 推荐用的作品特征：画像按标签、类型、作者累计兴趣，重排按作者、类型打散。 */
public record ContentFeatures(long articleId, long authorId, ArticleType type, Instant publishedAt, List<Long> tagIds) {
    public ContentFeatures {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(publishedAt, "publishedAt");
        tagIds = tagIds == null ? List.of() : List.copyOf(tagIds);
    }
}
