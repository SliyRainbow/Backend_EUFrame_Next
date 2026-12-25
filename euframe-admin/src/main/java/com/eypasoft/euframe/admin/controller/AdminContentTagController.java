package com.eypasoft.euframe.admin.controller;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.content.api.ManageContentTagsUseCase;
import com.eypasoft.euframe.content.api.ManageContentTagsUseCase.TagFilter;
import com.eypasoft.euframe.content.api.query.ContentTagView;
import com.eypasoft.euframe.recommendation.api.ManageInterestOptionsUseCase;
import com.eypasoft.euframe.recommendation.api.InterestOptionView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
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

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * 管理后台标签与同义词治理控制器（支持算法推荐候选、人工审核合并、直接新增同义词词条及排除误报）。
 *
 * <p>与分类体系同属内容运营范畴，{@code EDITOR}（编辑）与 {@code ADMIN}（管理员）均可操作。</p>
 */
@RestController
@PreAuthorize("hasRole('EDITOR')")
@RequestMapping("/api/v1/admin/content/tags")
@Validated
public class AdminContentTagController {
    private final ManageContentTagsUseCase tags;
    private final ManageInterestOptionsUseCase interestOptions;

    public AdminContentTagController(ManageContentTagsUseCase tags) {
        this(tags, Optional.empty());
    }

    @Autowired
    public AdminContentTagController(
            ManageContentTagsUseCase tags,
            Optional<ManageInterestOptionsUseCase> interestOptions
    ) {
        this.tags = tags;
        this.interestOptions = interestOptions.orElse(null);
    }

    @GetMapping(produces = "application/json")
    public ApiData<PageResult<ContentTagView.TagSummary>> list(
            @RequestParam(required = false) @Size(max = 60) String keyword,
            @RequestParam(required = false) @Size(max = 24) String filter,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size
    ) {
        String normalizedFilter = filter == null || filter.isBlank()
                ? "ALL" : filter.trim().toUpperCase(Locale.ROOT);
        return switch (normalizedFilter) {
            case "ALL" -> new ApiData<>(tags.listTags(keyword, TagFilter.ALL, null, page, size));
            case "WITH_ALIASES" -> new ApiData<>(tags.listTags(keyword, TagFilter.WITH_ALIASES, null, page, size));
            case "ALIASED" -> new ApiData<>(tags.listTags(keyword, TagFilter.ALIASED, null, page, size));
            case "ONBOARDING" -> {
                List<Long> onboardingIds = interestOptions == null
                        ? List.of()
                        : interestOptions.listOptions().stream().map(InterestOptionView::tagId).toList();
                yield new ApiData<>(tags.listTags(keyword, TagFilter.ALL, onboardingIds, page, size));
            }
            default -> throw new BusinessException(400, "不支持的标签筛选条件");
        };
    }

    /** 算法挖掘出的潜在同义标签候选列表（按置信度排序，自动过滤已排除对）。 */
    @GetMapping(value = "/candidates", produces = "application/json")
    public ApiData<List<ContentTagView.AliasCandidate>> candidates(
            @RequestParam(defaultValue = "12") @Min(1) @Max(50) int limit
    ) {
        return new ApiData<>(tags.recommendCandidates(limit));
    }

    /** 标记两个标签并非同义词，后续算法候选不再重复推荐。 */
    @PutMapping("/exclusions")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void excludeCandidatePair(
            @Valid @RequestBody ExcludePairRequest request,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        long operatorId = requireOperatorId(operator);
        tags.excludeCandidatePair(request.firstTagId(), request.secondTagId(), operatorId);
    }

    @GetMapping(value = "/{tagId}/aliases", produces = "application/json")
    public ApiData<List<ContentTagView.TagRef>> aliases(@PathVariable @Positive long tagId) {
        return new ApiData<>(tags.aliasesOf(tagId));
    }

    /** 直接按词条名称为当前规范标签新增一个同义词（词条不存在时自动建档并绑定，已存在时自动归并作品）。 */
    @PostMapping(value = "/{tagId}/aliases", produces = "application/json")
    public ApiData<ContentTagView.AliasResult> addAliasByName(
            @PathVariable @Positive long tagId,
            @Valid @RequestBody CreateAliasByNameRequest request,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        long operatorId = requireOperatorId(operator);
        return new ApiData<>(tags.addAliasByName(tagId, request.aliasName(), operatorId));
    }

    /** 将指定标签归并为目标规范标签的同义词，并同步将已关联作品迁移至目标规范标签（不可逆归并）。 */
    @PutMapping(value = "/{tagId}/alias", produces = "application/json")
    public ApiData<ContentTagView.AliasResult> alias(
            @PathVariable @Positive long tagId,
            @Valid @RequestBody AliasRequest request,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        long operatorId = requireOperatorId(operator);
        return new ApiData<>(tags.alias(tagId, request.canonicalTagId(), operatorId));
    }

    /** 解除指定标签的同义词映射关系；后续新增投稿不再自动替换该词条，已迁移的历史作品保持不变。 */
    @DeleteMapping("/{tagId}/alias")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeAlias(@PathVariable @Positive long tagId) {
        tags.removeAlias(tagId);
    }

    private static long requireOperatorId(AuthenticatedUser operator) {
        if (operator == null || operator.getId() == null) throw new BusinessException(401, "请先登录");
        return operator.getId();
    }

    record AliasRequest(@NotNull @Positive Long canonicalTagId) { }

    record CreateAliasByNameRequest(@NotBlank @Size(max = 60) String aliasName) { }

    record ExcludePairRequest(@NotNull @Positive Long firstTagId, @NotNull @Positive Long secondTagId) { }
}
