package com.eypasoft.euframe.admin.controller;

import org.springframework.security.access.prepost.PreAuthorize;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.moderation.application.port.in.ManageUserSanctionsUseCase;
import com.eypasoft.euframe.moderation.application.port.in.ManageUserSanctionsUseCase.SanctionRecord;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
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

/**
 * 禁言处置。挂在 /api/v1/admin/users 之下（SecurityConfig 已限 EDITOR），
 * 与举报中心解耦——也可以不经举报直接处置某个用户。
 */
@RestController
@PreAuthorize("hasRole('EDITOR')")
@RequestMapping("/api/v1/admin/users")
@Validated
public class AdminUserSanctionController {

    private final ManageUserSanctionsUseCase sanctions;

    public AdminUserSanctionController(ManageUserSanctionsUseCase sanctions) {
        this.sanctions = sanctions;
    }

    @GetMapping(value = "/{id}/sanctions", produces = "application/json")
    public ApiData<List<SanctionRecord>> history(
            @PathVariable @Positive long id,
            @RequestParam(defaultValue = "20") @Min(1) @Max(50) int limit
    ) {
        return new ApiData<>(sanctions.history(id, limit));
    }

    @PostMapping(value = "/{id}/mute", produces = "application/json")
    public ApiData<SanctionRecord> mute(
            @PathVariable @Positive long id,
            @Valid @RequestBody MuteRequest request,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        return new ApiData<>(sanctions.mute(id, requireOperator(operator), request.days(), request.reason()));
    }

    @PostMapping(value = "/{id}/unmute", produces = "application/json")
    public ApiData<String> unmute(
            @PathVariable @Positive long id,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        sanctions.unmute(id, requireOperator(operator));
        return new ApiData<>("已解除禁言");
    }

    private static long requireOperator(AuthenticatedUser operator) {
        if (operator == null || operator.getId() == null || operator.getId() <= 0) {
            throw new BusinessException(401, "请先登录");
        }
        return operator.getId();
    }

    /** @param days 禁言天数；不传或 <= 0 表示永久（需人工解除） */
    record MuteRequest(
            @Max(3650) Integer days,
            @Size(max = 500) String reason
    ) { }
}
