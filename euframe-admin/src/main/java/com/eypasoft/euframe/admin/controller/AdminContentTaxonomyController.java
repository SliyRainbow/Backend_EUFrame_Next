package com.eypasoft.euframe.admin.controller;

import com.eypasoft.euframe.admin.service.AdminContentTaxonomyService;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.content.api.ManageContentTaxonomyUseCase;
import com.eypasoft.euframe.content.api.query.ContentTaxonomyView;
import com.eypasoft.euframe.content.api.model.ArticleType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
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
import java.util.Locale;

/**
 * 管理后台作品分类目录控制器：按五大内容主分区（视频/音乐/文学/图集/游戏）维护两级子分类树。
 */
@RestController
@Validated
@PreAuthorize("hasRole('EDITOR')")
@RequestMapping("/api/v1/admin/content/taxonomy")
public class AdminContentTaxonomyController {
    private final AdminContentTaxonomyService taxonomy;

    public AdminContentTaxonomyController(AdminContentTaxonomyService taxonomy) {
        this.taxonomy = taxonomy;
    }

    @GetMapping(produces = "application/json")
    public ApiData<ContentTaxonomyView.Catalog> catalog(
            @RequestParam(required = false) String type
    ) {
        return new ApiData<>(taxonomy.catalog(parseOptionalType(type)));
    }

    @PostMapping(value = "/terms", produces = "application/json")
    @ResponseStatus(HttpStatus.CREATED)
    public ResponseEntity<ApiData<ContentTaxonomyView.Term>> createTerm(
            @RequestParam String type,
            @Valid @RequestBody TermRequest request
    ) {
        var term = taxonomy.createTerm(parseRequiredType(type), request.toCommand());
        return ResponseEntity.created(URI.create("/api/v1/admin/content/taxonomy/terms/" + term.id()))
                .body(new ApiData<>(term));
    }

    @PutMapping(value = "/terms/{id}", produces = "application/json")
    public ApiData<ContentTaxonomyView.Term> updateTerm(
            @PathVariable @Positive long id,
            @Valid @RequestBody TermRequest request
    ) {
        return new ApiData<>(taxonomy.updateTerm(id, request.toCommand()));
    }

    @DeleteMapping("/terms/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteTerm(@PathVariable @Positive long id) {
        taxonomy.deleteTerm(id);
    }

    private static ArticleType parseOptionalType(String value) {
        if (value == null || value.isBlank()) return null;
        return parseRequiredType(value);
    }

    private static ArticleType parseRequiredType(String value) {
        if (value == null || value.isBlank()) {
            throw new BusinessException(400, "必须指定内容主分区");
        }
        try {
            return ArticleType.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw new BusinessException(400, "不支持的内容主分区");
        }
    }

    public record TermRequest(
            @NotBlank @Size(max = 64) String key,
            @NotBlank @Size(max = 100) String nameZh,
            @NotBlank @Size(max = 100) String nameEn,
            @Size(max = 1000) String description,
            @Size(max = 128) String icon,
            Long parentId,
            boolean active,
            @Min(0) @Max(1_000_000) int position
    ) {
        public TermRequest(
                String key,
                String nameZh,
                String nameEn,
                String description,
                Long parentId,
                boolean active,
                int position
        ) {
            this(key, nameZh, nameEn, description, null, parentId, active, position);
        }

        ManageContentTaxonomyUseCase.TermCommand toCommand() {
            return new ManageContentTaxonomyUseCase.TermCommand(
                    key, nameZh, nameEn, description, icon, parentId, active, position
            );
        }
    }
}
