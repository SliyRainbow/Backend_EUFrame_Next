package com.eypasoft.euframe.admin.controller;

import org.springframework.security.access.prepost.PreAuthorize;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.ApiData;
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

/** 版主任免。挂在 /api/v1/admin 下，只有管理员可达（版主自己不能发展下线）。 */
@RestController
@PreAuthorize("hasRole('ADMIN')")
@RequestMapping("/api/v1/admin/forum")
@Validated
public class AdminForumModeratorController {

    private final ManageForumModeratorsUseCase moderators;

    public AdminForumModeratorController(ManageForumModeratorsUseCase moderators) {
        this.moderators = moderators;
    }

    @GetMapping(value = "/boards/{boardId}/moderators", produces = "application/json")
    public ApiData<List<ModeratorEntry>> list(@PathVariable @Positive long boardId) {
        return new ApiData<>(moderators.list(boardId));
    }

    @PostMapping(value = "/boards/{boardId}/moderators", produces = "application/json")
    public ApiData<String> grant(
            @PathVariable @Positive long boardId,
            @Valid @RequestBody ModeratorRequest request,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        boolean added = moderators.grant(boardId, request.userId(), requireOperator(operator));
        return new ApiData<>(added ? "已任命为版主" : "该用户已是本版块版主");
    }

    @PostMapping(value = "/boards/{boardId}/moderators/remove", produces = "application/json")
    public ApiData<String> revoke(
            @PathVariable @Positive long boardId,
            @Valid @RequestBody ModeratorRequest request,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        boolean removed = moderators.revoke(boardId, request.userId(), requireOperator(operator));
        return new ApiData<>(removed ? "已移出版主" : "该用户本来就不是版主");
    }

    @GetMapping(value = "/moderators/applications", produces = "application/json")
    public ApiData<List<ManageForumModeratorsUseCase.ApplicationEntry>> listApplications(
            @RequestParam(required = false) String status
    ) {
        return new ApiData<>(moderators.listApplications(status));
    }

    @PostMapping(value = "/moderators/applications/{id}/approve", produces = "application/json")
    public ApiData<String> approve(
            @PathVariable @Positive long id,
            @RequestBody(required = false) HandleRequest request,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        moderators.approveApplication(id, requireOperator(operator), request == null ? null : request.note());
        return new ApiData<>("已批准并授予版主权限");
    }

    @PostMapping(value = "/moderators/applications/{id}/reject", produces = "application/json")
    public ApiData<String> reject(
            @PathVariable @Positive long id,
            @RequestBody(required = false) HandleRequest request,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        moderators.rejectApplication(id, requireOperator(operator), request == null ? null : request.note());
        return new ApiData<>("已驳回申请");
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
