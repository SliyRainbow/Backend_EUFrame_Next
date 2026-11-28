package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.content.application.port.in.GetContentTaxonomyUseCase;
import com.eypasoft.euframe.content.application.query.ContentTaxonomyView;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/content/taxonomy")
public class ContentTaxonomyController {
    private final GetContentTaxonomyUseCase taxonomy;

    public ContentTaxonomyController(GetContentTaxonomyUseCase taxonomy) {
        this.taxonomy = taxonomy;
    }

    @GetMapping(produces = "application/json")
    public ApiData<ContentTaxonomyView.Catalog> catalog(
            @RequestParam(required = false) String type,
            @RequestParam(defaultValue = "true") boolean activeOnly
    ) {
        return new ApiData<>(taxonomy.getCatalog(parseType(type), activeOnly));
    }

    static ArticleType parseType(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return ArticleType.valueOf(value.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw new BusinessException("不支持的内容类型");
        }
    }
}
