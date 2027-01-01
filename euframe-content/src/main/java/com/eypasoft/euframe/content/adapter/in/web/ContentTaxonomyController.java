package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.utils.EnumQueryParams;
import com.eypasoft.euframe.content.api.GetContentTaxonomyUseCase;
import com.eypasoft.euframe.content.api.query.ContentTaxonomyView;
import com.eypasoft.euframe.content.api.model.ArticleType;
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
        return new ApiData<>(taxonomy.getCatalog(
                EnumQueryParams.parseOptional(type, ArticleType.class, "不支持的内容类型"),
                activeOnly
        ));
    }
}
