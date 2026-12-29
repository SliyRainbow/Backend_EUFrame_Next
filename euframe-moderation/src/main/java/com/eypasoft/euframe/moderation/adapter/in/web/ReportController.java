package com.eypasoft.euframe.moderation.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedPrincipals;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.moderation.application.port.in.MyReportsQuery;
import com.eypasoft.euframe.moderation.application.port.in.SubmitReportUseCase;
import com.eypasoft.euframe.moderation.application.query.ReportView;
import com.eypasoft.euframe.moderation.domain.ReportTargetType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 用户侧举报入口。四类目标（作品/帖子/回复/评论/用户）共用这一个端点——
 * 前端只需换 targetType，不必每个域各配一套 URL。
 */
@RestController
@RequestMapping("/api/v1/moderation/reports")
@Validated
public class ReportController {

    private final SubmitReportUseCase reports;
    private final MyReportsQuery myReports;

    public ReportController(SubmitReportUseCase reports, MyReportsQuery myReports) {
        this.reports = reports;
        this.myReports = myReports;
    }

    @GetMapping(value = "/mine", produces = "application/json")
    public ApiData<PageResult<ReportView.MyItem>> myReports(
            @RequestParam(required = false) @Size(max = 16) String status,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        long userId = AuthenticatedPrincipals.requireUserId(user, "请先登录");
        return new ApiData<>(myReports.listMine(userId, status, page, size));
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
