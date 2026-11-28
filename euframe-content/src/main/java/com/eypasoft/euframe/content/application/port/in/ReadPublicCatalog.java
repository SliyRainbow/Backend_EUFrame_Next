package com.eypasoft.euframe.content.application.port.in;

import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ContentRating;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Discoverable work metadata. Reading the directory produces no engagement events or media grants. */
public interface ReadPublicCatalog {
    List<Article> list(ArticleType type, Instant beforeTime, long beforeId, int limit);
    Optional<Article> find(long id);

    record Article(String id, ArticleType type, String title, ContentRating rating, Instant publishedAt) { }
}
