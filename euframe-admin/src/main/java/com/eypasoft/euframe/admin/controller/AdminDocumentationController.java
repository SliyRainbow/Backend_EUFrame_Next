package com.eypasoft.euframe.admin.controller;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.content.api.ManageDocumentationUseCase;
import com.eypasoft.euframe.content.api.query.DocumentationView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;

/** Staff documentation endpoints delegate publication and persistence to the content module. */
@RestController
@Validated
@PreAuthorize("hasRole('EDITOR')")
@RequestMapping("/api/v1/admin/content/documents")
public class AdminDocumentationController {
    private final ManageDocumentationUseCase documents;
    public AdminDocumentationController(ManageDocumentationUseCase documents) { this.documents = documents; }

    @GetMapping(produces = "application/json")
    public ApiData<PageResult<DocumentationView.Summary>> list(@RequestParam(defaultValue = "") @Size(max = 100) String keyword,
            @RequestParam(required = false) Long categoryId, @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) { return new ApiData<>(documents.list(keyword, categoryId, page, size)); }

    @GetMapping(value = "/{id}", produces = "application/json")
    public ApiData<DocumentationView.Detail> edit(@PathVariable long id) { return new ApiData<>(documents.edit(id)); }

    @PostMapping(produces = "application/json")
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<ApiData<DocumentationView.Detail>> create(
            @Valid @RequestBody DocumentationView.Write write, @AuthenticationPrincipal AuthenticatedUser user) {
        var document = documents.save(null, write, operator(user));
        return ResponseEntity.created(URI.create("/api/v1/admin/content/documents/" + document.id()))
                .body(new ApiData<>(document));
    }

    @PutMapping(value = "/{id}", produces = "application/json")
    public ApiData<DocumentationView.Detail> update(@PathVariable long id, @Valid @RequestBody DocumentationView.Write write,
                                                   @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(documents.save(id, write, operator(user)));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable long id, @RequestParam @Min(0) long version) {
        documents.delete(id, version);
    }

    @PostMapping(value = "/categories", produces = "application/json")
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<ApiData<DocumentationView.Category>> createCategory(@Valid @RequestBody DocumentationView.CategoryWrite write) {
        var category = documents.saveCategory(null, write);
        return ResponseEntity.created(URI.create("/api/v1/admin/content/documents/categories/" + category.id()))
                .body(new ApiData<>(category));
    }

    @PutMapping(value = "/categories/{id}", produces = "application/json")
    public ApiData<DocumentationView.Category> updateCategory(@PathVariable long id, @Valid @RequestBody DocumentationView.CategoryWrite write) {
        return new ApiData<>(documents.saveCategory(id, write));
    }

    @DeleteMapping("/categories/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteCategory(@PathVariable long id, @RequestParam @Min(0) long version) {
        documents.deleteCategory(id, version);
    }

    private static long operator(AuthenticatedUser user) {
        if (user == null || user.getId() == null) throw new BusinessException(401, "请先登录");
        return user.getId();
    }
}
