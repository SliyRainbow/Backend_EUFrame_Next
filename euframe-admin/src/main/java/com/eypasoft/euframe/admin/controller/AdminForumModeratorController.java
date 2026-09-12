package com.eypasoft.euframe.admin.controller;

import org.springframework.security.access.prepost.PreAuthorize;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.forum.application.port.in.ManageForumModeratorsUseCase;
import com.eypasoft.euframe.forum.application.port.in.ManageForumModeratorsUseCase.ModeratorEntry;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 版主任免。挂在 /api/admin 下，只有管理员可达（版主自己不能发展下线）。 */
@RestController
@PreAuthorize("hasRole('ADMIN')")
@RequestMapping("/api/admin/forum")
@Validated
public class AdminForumModeratorController {

    private final ManageForumModeratorsUseCase moderators;

    public AdminForumModeratorController(ManageForumModeratorsUseCase moderators) {
        this.moderators = moderators;
    }

    @GetMapping("/boards/{boardId}/moderators")
    public Result<List<ModeratorEntry>> list(@PathVariable @Positive long boardId) {
        return Result.success(moderators.list(boardId));
    }

    @PostMapping("/boards/{boardId}/moderators")
    public Result<String> grant(
            @PathVariable @Positive long boardId,
            @Valid @RequestBody ModeratorRequest request,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        boolean added = moderators.grant(boardId, request.userId(), requireOperator(operator));
        return Result.success(added ? "已任命为版主" : "该用户已是本版块版主");
    }

    @PostMapping("/boards/{boardId}/moderators/remove")
    public Result<String> revoke(
            @PathVariable @Positive long boardId,
            @Valid @RequestBody ModeratorRequest request,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        boolean removed = moderators.revoke(boardId, request.userId(), requireOperator(operator));
        return Result.success(removed ? "已移出版主" : "该用户本来就不是版主");
    }

    @GetMapping("/moderator-applications")
    public Result<List<ManageForumModeratorsUseCase.ApplicationEntry>> listApplications(
            @RequestParam(required = false) String status
    ) {
        return Result.success(moderators.listApplications(status));
    }

    @PostMapping("/moderator-applications/{id}/approve")
    public Result<String> approve(
            @PathVariable @Positive long id,
            @RequestBody(required = false) HandleRequest request,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        moderators.approveApplication(id, requireOperator(operator), request == null ? null : request.note());
        return Result.success("已批准并授予版主权限");
    }

    @PostMapping("/moderator-applications/{id}/reject")
    public Result<String> reject(
            @PathVariable @Positive long id,
            @RequestBody(required = false) HandleRequest request,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        moderators.rejectApplication(id, requireOperator(operator), request == null ? null : request.note());
        return Result.success("已驳回申请");
    }

    private static long requireOperator(AuthenticatedUser operator) {
        if (operator == null || operator.getId() == null || operator.getId() <= 0) {
            throw new BusinessException(401, "请先登录");
        }
        return operator.getId();
    }

    record ModeratorRequest(@Positive long userId) { }

    record HandleRequest(String note) { }
}
