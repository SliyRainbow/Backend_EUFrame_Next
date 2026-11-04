package com.eypasoft.euframe.admin.controller;

import org.springframework.security.access.prepost.PreAuthorize;

import com.eypasoft.euframe.admin.service.AdminContentTaxonomyService;
import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.content.application.port.in.ManageContentTaxonomyUseCase;
import com.eypasoft.euframe.content.application.query.ContentTaxonomyView;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@PreAuthorize("hasRole('EDITOR')")
@RequestMapping("/api/admin/content/taxonomy")
public class AdminContentTaxonomyController {
    private final AdminContentTaxonomyService taxonomy;

    public AdminContentTaxonomyController(AdminContentTaxonomyService taxonomy) {
        this.taxonomy = taxonomy;
    }

    @GetMapping
    public Result<ContentTaxonomyView.Catalog> catalog(
            @RequestParam(required = false) String type
    ) {
        return Result.success(taxonomy.catalog(parseType(type)));
    }

    @PostMapping("/dimensions")
    public Result<ContentTaxonomyView.Dimension> createDimension(
            @RequestParam String type,
            @Valid @RequestBody DimensionRequest request
    ) {
        return Result.success(taxonomy.create(parseType(type), request.toCommand()));
    }

    @PutMapping("/dimensions/{id}")
    public Result<ContentTaxonomyView.Dimension> updateDimension(
            @PathVariable long id,
            @Valid @RequestBody DimensionRequest request
    ) {
        return Result.success(taxonomy.updateDimension(id, request.toCommand()));
    }

    @PostMapping("/dimensions/{dimensionId}/terms")
    public Result<ContentTaxonomyView.Term> createTerm(
            @PathVariable long dimensionId,
            @Valid @RequestBody TermRequest request
    ) {
        return Result.success(taxonomy.createTerm(dimensionId, request.toCommand()));
    }

    @PutMapping("/terms/{id}")
    public Result<ContentTaxonomyView.Term> updateTerm(
            @PathVariable long id,
            @Valid @RequestBody TermRequest request
    ) {
        return Result.success(taxonomy.updateTerm(id, request.toCommand()));
    }

    private static ArticleType parseType(String value) {
        try {
            return ArticleType.valueOf(value.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (RuntimeException exception) {
            throw new com.eypasoft.euframe.common.exception.BusinessException("不支持的内容类型");
        }
    }

    public record DimensionRequest(
            @NotBlank @Size(max = 64) String key,
            @NotBlank @Size(max = 100) String nameZh,
            @NotBlank @Size(max = 100) String nameEn,
            @Size(max = 1000) String description,
            ContentTaxonomyView.SelectionMode selectionMode,
            boolean active,
            @Min(0) @Max(1_000_000) int position
    ) {
        ManageContentTaxonomyUseCase.DimensionCommand toCommand() {
            return new ManageContentTaxonomyUseCase.DimensionCommand(key, nameZh, nameEn, description,
                    selectionMode, active, position);
        }
    }

    public record TermRequest(
            @NotBlank @Size(max = 64) String key,
            @NotBlank @Size(max = 100) String nameZh,
            @NotBlank @Size(max = 100) String nameEn,
            @Size(max = 1000) String description,
            Long parentId,
            boolean active,
            @Min(0) @Max(1_000_000) int position
    ) {
        ManageContentTaxonomyUseCase.TermCommand toCommand() {
            return new ManageContentTaxonomyUseCase.TermCommand(key, nameZh, nameEn, description,
                    parentId, active, position);
        }
    }
}
