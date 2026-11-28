package com.eypasoft.euframe.admin.controller;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.content.application.port.in.ManageContentTagsUseCase;
import com.eypasoft.euframe.content.application.query.ContentTagView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 标签治理：按用量看标签，把同义词并到规范标签上。与分类体系同属内容运营，编辑即可操作。
 *
 * <p>只依赖 content 的入站端口——admin 是 BFF。</p>
 */
@RestController
@PreAuthorize("hasRole('EDITOR')")
@RequestMapping("/api/v1/admin/content/tags")
@Validated
public class AdminContentTagController {
    private final ManageContentTagsUseCase tags;

    public AdminContentTagController(ManageContentTagsUseCase tags) {
        this.tags = tags;
    }

    @GetMapping(produces = "application/json")
    public ApiData<PageResult<ContentTagView.TagSummary>> list(
            @RequestParam(required = false) @Size(max = 60) String keyword,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size
    ) {
        return new ApiData<>(tags.listTags(keyword, page, size));
    }

    @GetMapping(value = "/{tagId}/aliases", produces = "application/json")
    public ApiData<List<ContentTagView.TagRef>> aliases(@PathVariable @Positive long tagId) {
        return new ApiData<>(tags.aliasesOf(tagId));
    }

    /** 把这个标签设为 canonicalTagId 的同义词：挂着它的作品当场改挂规范标签，不可撤回。 */
    @PutMapping(value = "/{tagId}/alias", produces = "application/json")
    public ApiData<ContentTagView.AliasResult> alias(
            @PathVariable @Positive long tagId,
            @Valid @RequestBody AliasRequest request,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        if (operator == null || operator.getId() == null) throw new BusinessException(401, "请先登录");
        return new ApiData<>(tags.alias(tagId, request.canonicalTagId(), operator.getId()));
    }

    /** 取消同义词：以后填这个名字不再被替换，已经改挂的作品保持不变。 */
    @DeleteMapping("/{tagId}/alias")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeAlias(@PathVariable @Positive long tagId) {
        tags.removeAlias(tagId);
    }

    record AliasRequest(@NotNull @Positive Long canonicalTagId) { }
}
