package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.content.api.query.ContentArticleDetailView;

import com.eypasoft.euframe.content.application.port.out.ContentArticleReader;
import org.springframework.cache.annotation.CacheConfig;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/** Internal immutable snapshot. Only the viewer-aware query service exposes it to callers. */
@Component
@CacheConfig(cacheResolver = "revisionCacheResolver")
public class CachedContentArticleDetails {
    private final ContentArticleReader articles;
    private final ArticleDetailViewAssembler views;

    public CachedContentArticleDetails(ContentArticleReader articles, ArticleDetailViewAssembler views) {
        this.articles = articles;
        this.views = views;
    }

    @Transactional(readOnly = true)
    @Cacheable(cacheNames = "content-article", key = "#articleId", unless = "#result == null")
    public Optional<ContentArticleDetailView> read(long articleId) {
        return articles.findPublishedSnapshot(articleId).map(views::assemblePublic);
    }
}
