package com.eypasoft.euframe.admin.controller;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedPrincipals;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.forum.api.ManageForumTagsUseCase;
import com.eypasoft.euframe.forum.api.ManageForumTagsUseCase.TagListFilter;
import com.eypasoft.euframe.forum.application.query.ForumAdministrationView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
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
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.Locale;

/**
 * 社区论坛话题（{@code TOPIC}）与帖子微标签（{@code TAG}）管理后台控制器。
 *
 * <p>支持官方推荐话题新建与冷启动置顶、错别字重命名、散落话题/标签合并、违规词条摘除及空置孤儿词条一键清理。
 * 与论坛版块同属日常社区运营范畴，{@code EDITOR}（编辑）与 {@code ADMIN}（管理员）均可操作。</p>
 */
@RestController
@PreAuthorize("hasRole('EDITOR')")
@RequestMapping("/api/v1/admin/forum/tags")
@Validated
public class AdminForumTagController {
    private final ManageForumTagsUseCase forumTags;

    public AdminForumTagController(ManageForumTagsUseCase forumTags) {
        this.forumTags = forumTags;
    }

    @GetMapping(produces = "application/json")
    public ApiData<PageResult<ForumAdministrationView.TagItem>> list(
            @RequestParam(required = false) @Size(max = 16) String filter,
            @RequestParam(required = false) @Size(max = 32) String keyword,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size
    ) {
        TagListFilter parsedFilter = parseFilter(filter);
        return new ApiData<>(forumTags.listTags(parsedFilter, keyword, page, size));
    }

    @PostMapping(produces = "application/json")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiData<ForumAdministrationView.TagItem> create(
            @Valid @RequestBody CreateTagRequest request,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        return new ApiData<>(forumTags.createTag(
                request.kind(),
                request.name(),
                Boolean.TRUE.equals(request.pinned()),
                AuthenticatedPrincipals.requireUserId(operator, "请先登录")
        ));
    }

    @PutMapping(value = "/{tagId}", produces = "application/json")
    public ApiData<ForumAdministrationView.TagItem> rename(
            @PathVariable @Positive long tagId,
            @Valid @RequestBody RenameTagRequest request,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        return new ApiData<>(forumTags.renameTag(tagId, request.name(), AuthenticatedPrincipals.requireUserId(operator, "请先登录")));
    }

    @PutMapping(value = "/{tagId}/pin", produces = "application/json")
    public ApiData<ForumAdministrationView.TagItem> pin(
            @PathVariable @Positive long tagId,
            @Valid @RequestBody PinTagRequest request,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        return new ApiData<>(forumTags.pinTag(tagId, request.pinned(), AuthenticatedPrincipals.requireUserId(operator, "请先登录")));
    }

    @PostMapping(value = "/{tagId}/merge", produces = "application/json")
    public ApiData<ForumAdministrationView.TagMergeResult> merge(
            @PathVariable @Positive long tagId,
            @Valid @RequestBody MergeTagRequest request,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        return new ApiData<>(forumTags.mergeTag(tagId, request.targetTagId(), AuthenticatedPrincipals.requireUserId(operator, "请先登录")));
    }

    @DeleteMapping("/{tagId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(
            @PathVariable @Positive long tagId,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        forumTags.deleteTag(tagId, AuthenticatedPrincipals.requireUserId(operator, "请先登录"));
    }

    @DeleteMapping(value = "/unused", produces = "application/json")
    public ApiData<ForumAdministrationView.TagPurgeResult> purgeUnused(
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        return new ApiData<>(forumTags.purgeUnusedTags(AuthenticatedPrincipals.requireUserId(operator, "请先登录")));
    }

    private static TagListFilter parseFilter(String raw) {
        if (raw == null || raw.isBlank()) return TagListFilter.TOPIC;
        return switch (raw.trim().toUpperCase(Locale.ROOT)) {
            case "TOPIC" -> TagListFilter.TOPIC;
            case "TAG" -> TagListFilter.TAG;
            case "UNUSED" -> TagListFilter.UNUSED;
            default -> throw new BusinessException(400, "不支持的话题/标签筛选条件");
        };
    }
    record CreateTagRequest(
            @Size(max = 8) String kind,
            @NotBlank(message = "请输入名称") @Size(max = 32, message = "话题/标签名称过长") String name,
            Boolean pinned
    ) { }

    record RenameTagRequest(
            @NotBlank(message = "请输入名称") @Size(max = 32, message = "话题/标签名称过长") String name
    ) { }

    record PinTagRequest(@NotNull Boolean pinned) { }

    record MergeTagRequest(@NotNull @Positive Long targetTagId) { }
}
