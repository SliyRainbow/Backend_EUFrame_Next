package com.eypasoft.euframe.content.domain.model;

import com.eypasoft.euframe.content.api.model.ContentRating;

import com.eypasoft.euframe.content.api.model.ContentDownloadSettings;

import com.eypasoft.euframe.content.api.model.ArticleVisibility;

import com.eypasoft.euframe.content.api.model.ArticleType;

import com.eypasoft.euframe.content.api.model.ArticleStatus;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * @param rejectionReason 作品被驳回、或被下架退回时审核员写给作者的原因；其它状态为 null。只给作者与审核员看，公开详情里没有
 */
public record ContentArticle(
        long id,
        long authorId,
        ArticleType type,
        ArticleStatus status,
        ArticleVisibility visibility,
        String title,
        String summary,
        String bodyHtml,
        Long coverAssetId,
        ContentRating rating,
        Instant publishedAt,
        Instant createdAt,
        Instant updatedAt,
        long version,
        List<String> tags,
        ArticleStatistics statistics,
        ArticleContent content,
        String rejectionReason,
        ContentDownloadSettings downloads
) {
    public ContentArticle(long id, long authorId, ArticleType type, ArticleStatus status, ArticleVisibility visibility,
            String title, String summary, String bodyHtml, Long coverAssetId, ContentRating rating, Instant publishedAt,
            Instant createdAt, Instant updatedAt, long version, List<String> tags, ArticleStatistics statistics,
            ArticleContent content, String rejectionReason) {
        this(id, authorId, type, status, visibility, title, summary, bodyHtml, coverAssetId, rating,
                publishedAt, createdAt, updatedAt, version, tags, statistics, content, rejectionReason, null);
    }

    public ContentArticle {
        if (id <= 0 || authorId <= 0) throw new IllegalArgumentException("article and author IDs must be positive");
        type = Objects.requireNonNull(type, "type");
        status = Objects.requireNonNull(status, "status");
        visibility = Objects.requireNonNull(visibility, "visibility");
        rating = Objects.requireNonNull(rating, "rating");
        statistics = Objects.requireNonNull(statistics, "statistics");
        content = Objects.requireNonNull(content, "content");
        if (type != content.type()) throw new IllegalArgumentException("article type must match its typed content");
        if (title == null || title.isBlank()) throw new IllegalArgumentException("article title must not be blank");
        title = title.trim();
        bodyHtml = bodyHtml == null ? "" : bodyHtml;
        if (coverAssetId != null && coverAssetId <= 0) throw new IllegalArgumentException("cover asset ID must be positive");
        if (status == ArticleStatus.PUBLISHED && publishedAt == null) {
            throw new IllegalArgumentException("published articles require publishedAt");
        }
        createdAt = Objects.requireNonNull(createdAt, "createdAt");
        updatedAt = Objects.requireNonNull(updatedAt, "updatedAt");
        if (version < 0) throw new IllegalArgumentException("article version must not be negative");
        tags = List.copyOf(Objects.requireNonNull(tags, "tags").stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(tag -> !tag.isEmpty())
                .distinct()
                .toList());
    }
}
