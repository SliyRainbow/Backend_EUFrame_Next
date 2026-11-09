package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.response.Result;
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
@RequestMapping("/api/content/documents")
public class DocumentationController {
    private final ReadDocumentationUseCase documents;
    public DocumentationController(ReadDocumentationUseCase documents) { this.documents = documents; }

    @GetMapping("/categories")
    public Result<List<DocumentationView.Category>> categories() { return Result.success(documents.categories()); }

    @GetMapping
    public Result<PageResult<DocumentationView.Summary>> list(@RequestParam(defaultValue = "") @Size(max = 100) String keyword,
            @RequestParam(required = false) Long categoryId, @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size) {
        return Result.success(documents.published(keyword, categoryId, page, size));
    }

    @GetMapping("/resolve")
    public Result<String> resolve(@RequestParam @Size(max = 512) String path) { return Result.success(documents.resolveRoute(path).orElse(null)); }

    @GetMapping("/{slug}")
    public Result<DocumentationView.Detail> read(@PathVariable @Size(max = 120) String slug) { return Result.success(documents.read(slug)); }
}
