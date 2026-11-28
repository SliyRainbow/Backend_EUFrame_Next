package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.content.application.port.in.GetContentTaxonomyUseCase;
import com.eypasoft.euframe.content.application.port.in.ReadPublicCatalog;
import com.eypasoft.euframe.content.application.port.in.ReadPublicCatalog.Article;
import com.eypasoft.euframe.content.application.query.ContentAccessPolicy;
import com.eypasoft.euframe.content.application.query.ContentTaxonomyView;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Public metadata shared by registered applications and first-party clients. */
@RestController
@RequestMapping("/api/v1")
public class PublicCatalogController {
    private final ReadPublicCatalog catalog;
    private final GetContentTaxonomyUseCase taxonomy;
    private final ContentAccessPolicy policy;

    public PublicCatalogController(ReadPublicCatalog catalog, GetContentTaxonomyUseCase taxonomy, ContentAccessPolicy policy) {
        this.catalog = catalog;
        this.taxonomy = taxonomy;
        this.policy = policy;
    }

    @GetMapping(value = "/articles", produces = "application/json")
    public ArticlePage list(@RequestParam(required = false) ArticleType type,
                            @RequestParam(defaultValue = "20") @Min(1) @Max(50) int pageSize,
                            @RequestParam(required = false) String pageToken) {
        var position = CatalogPageToken.parse(pageToken, type);
        List<Article> rows = catalog.list(type, position.time(), position.id(), pageSize + 1);
        if (rows.size() <= pageSize) return new ArticlePage(rows, null);
        return new ArticlePage(rows.subList(0, pageSize), CatalogPageToken.next(rows.get(pageSize - 1), type));
    }

    @GetMapping(value = "/articles/{articleId}", produces = "application/json")
    public ApiData<Article> get(@PathVariable @Positive long articleId) {
        return new ApiData<>(catalog.find(articleId).orElseThrow(() ->
                new BusinessException(404, "catalog.article_not_found", "公开目录中没有该作品")));
    }

    @GetMapping(value = "/taxonomy", produces = "application/json")
    public ApiData<ContentTaxonomyView.Catalog> taxonomy(@RequestParam(required = false) ArticleType type) {
        var enabled = policy.enabledTypes();
        var dimensions = taxonomy.getCatalog(type, true).dimensions().stream()
                .filter(dimension -> enabled.contains(dimension.articleType().name())).toList();
        return new ApiData<>(new ContentTaxonomyView.Catalog(dimensions));
    }

    public record ArticlePage(List<Article> data, String nextPageToken) { }
}
