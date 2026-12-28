package com.eypasoft.euframe.moderation.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedPrincipals;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.moderation.application.port.in.SubmitReportUseCase;
import com.eypasoft.euframe.moderation.domain.ReportTargetType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 用户侧举报入口。四类目标（作品/帖子/回复/评论/用户）共用这一个端点——
 * 前端只需换 targetType，不必每个域各配一套 URL。
 */
@RestController
@RequestMapping("/api/v1/moderation/reports")
public class ReportController {

    private final SubmitReportUseCase reports;

    public ReportController(SubmitReportUseCase reports) {
        this.reports = reports;
    }

    @PostMapping(produces = "application/json")
    public ApiData<Boolean> submit(
            @Valid @RequestBody SubmitReportRequest request,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        long userId = AuthenticatedPrincipals.requireUserId(user, "请先登录");
        ReportTargetType targetType = ReportTargetType.parse(request.targetType())
                .orElseThrow(() -> new BusinessException(400, "举报目标类型无效"));
        reports.submit(userId, targetType, request.targetId(), request.reason(), request.detail());
        return new ApiData<>(true);
    }

    record SubmitReportRequest(
            @NotBlank @Size(max = 16) String targetType,
            @Positive long targetId,
            @NotBlank @Size(max = 32) String reason,
            @Size(max = 500) String detail
    ) { }
}
