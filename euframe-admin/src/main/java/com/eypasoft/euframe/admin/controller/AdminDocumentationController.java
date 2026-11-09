package com.eypasoft.euframe.admin.controller;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.content.application.port.in.ManageDocumentationUseCase;
import com.eypasoft.euframe.content.application.query.DocumentationView;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Staff documentation endpoints delegate publication and persistence to the content module. */
@RestController
@Validated
@PreAuthorize("hasRole('EDITOR')")
@RequestMapping("/api/admin/content/documents")
public class AdminDocumentationController {
    private final ManageDocumentationUseCase documents;
    public AdminDocumentationController(ManageDocumentationUseCase documents) { this.documents = documents; }

    @GetMapping
    public Result<PageResult<DocumentationView.Summary>> list(@RequestParam(defaultValue = "") @Size(max = 100) String keyword,
            @RequestParam(required = false) Long categoryId, @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) { return Result.success(documents.list(keyword, categoryId, page, size)); }

    @GetMapping("/{id}")
    public Result<DocumentationView.Detail> edit(@PathVariable long id) { return Result.success(documents.edit(id)); }

    @PostMapping
    public Result<DocumentationView.Detail> create(@RequestBody DocumentationView.Write write, @AuthenticationPrincipal AuthenticatedUser user) {
        return Result.success(documents.save(null, write, operator(user)));
    }

    @PutMapping("/{id}")
    public Result<DocumentationView.Detail> update(@PathVariable long id, @RequestBody DocumentationView.Write write,
                                                   @AuthenticationPrincipal AuthenticatedUser user) {
        return Result.success(documents.save(id, write, operator(user)));
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable long id, @RequestParam @Min(0) long version) {
        documents.delete(id, version);
        return Result.success(null);
    }

    @PostMapping("/categories")
    public Result<DocumentationView.Category> createCategory(@RequestBody DocumentationView.CategoryWrite write) {
        return Result.success(documents.saveCategory(null, write));
    }

    @PutMapping("/categories/{id}")
    public Result<DocumentationView.Category> updateCategory(@PathVariable long id, @RequestBody DocumentationView.CategoryWrite write) {
        return Result.success(documents.saveCategory(id, write));
    }

    @DeleteMapping("/categories/{id}")
    public Result<Void> deleteCategory(@PathVariable long id, @RequestParam @Min(0) long version) {
        documents.deleteCategory(id, version);
        return Result.success(null);
    }

    private static long operator(AuthenticatedUser user) {
        if (user == null || user.getId() == null) throw new BusinessException(401, "请先登录");
        return user.getId();
    }
}
