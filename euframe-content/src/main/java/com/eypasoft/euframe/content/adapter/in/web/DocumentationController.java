package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.content.application.port.in.ReadDocumentationUseCase;
import com.eypasoft.euframe.content.application.query.DocumentationView;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import java.util.List;

@RestController
@Validated
@RequestMapping("/api/v1/content/documents")
public class DocumentationController {
    private final ReadDocumentationUseCase documents;
    public DocumentationController(ReadDocumentationUseCase documents) { this.documents = documents; }

    @GetMapping(value = "/categories", produces = "application/json")
    public ApiData<List<DocumentationView.Category>> categories() { return new ApiData<>(documents.categories()); }

    @GetMapping(produces = "application/json")
    public ApiData<PageResult<DocumentationView.Summary>> list(@RequestParam(defaultValue = "") @Size(max = 100) String keyword,
            @RequestParam(required = false) Long categoryId, @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size) {
        return new ApiData<>(documents.published(keyword, categoryId, page, size));
    }

    @GetMapping(value = "/resolve", produces = "application/json")
    public ApiData<String> resolve(@RequestParam @Size(max = 512) String path) { return new ApiData<>(documents.resolveRoute(path).orElse(null)); }

    @GetMapping(value = "/{slug}", produces = "application/json")
    public ApiData<DocumentationView.Detail> read(@PathVariable @Size(max = 120) String slug) { return new ApiData<>(documents.read(slug)); }
}
