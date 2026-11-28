package com.eypasoft.euframe.admin.controller;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.interaction.application.port.in.ModerateCommentsUseCase;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Locale;

/**
 * 评论管理：翻看全站的作品评论，删除违规评论（附原因，作者收到通知）。编辑即可操作。
 *
 * <p>只依赖 interaction 契约的入站端口——admin 是 BFF。</p>
 */
@RestController
@PreAuthorize("hasRole('EDITOR')")
@RequestMapping("/api/v1/admin/comments")
@Validated
public class AdminCommentController {

    private final ModerateCommentsUseCase comments;

    public AdminCommentController(ModerateCommentsUseCase comments) {
        this.comments = comments;
    }

    /** @param status visible（默认）或 deleted */
    @GetMapping(produces = "application/json")
    public ApiData<PageResult<ModerateCommentsUseCase.Item>> list(
            @RequestParam(required = false) @Size(max = 100) String keyword,
            @RequestParam(required = false) @Positive Long articleId,
            @RequestParam(required = false) @Positive Long userId,
            @RequestParam(defaultValue = "visible") @Size(max = 16) String status,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size
    ) {
        return new ApiData<>(comments.list(
                new ModerateCommentsUseCase.Query(keyword, articleId, userId, parseStatus(status)),
                new PageWindow(page - 1, size)));
    }

    @PostMapping(value = "/{id}/approve", produces = "application/json")
    public ApiData<ModerateCommentsUseCase.Approval> approve(
            @PathVariable @Positive long id,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        if (operator == null || operator.getId() == null) throw new BusinessException(401, "请先登录");
        return new ApiData<>(comments.approve(id, operator.getId()));
    }

    @PostMapping(value = "/{id}/delete", produces = "application/json")
    public ApiData<ModerateCommentsUseCase.Deletion> delete(
            @PathVariable @Positive long id,
            @Valid @RequestBody DeleteRequest request,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        if (operator == null || operator.getId() == null) throw new BusinessException(401, "请先登录");
        return new ApiData<>(comments.delete(id, request.reason(), operator.getId()));
    }

    private static ModerateCommentsUseCase.Status parseStatus(String raw) {
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "visible" -> ModerateCommentsUseCase.Status.VISIBLE;
            case "pending" -> ModerateCommentsUseCase.Status.PENDING;
            case "deleted" -> ModerateCommentsUseCase.Status.DELETED;
            default -> throw new BusinessException(400, "筛选条件无效");
        };
    }

    record DeleteRequest(@NotBlank(message = "请填写删除原因") @Size(max = 500, message = "删除原因最长 500 字") String reason) { }
}
