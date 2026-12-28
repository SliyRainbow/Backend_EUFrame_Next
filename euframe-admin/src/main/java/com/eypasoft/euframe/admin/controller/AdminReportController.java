package com.eypasoft.euframe.admin.controller;

import org.springframework.security.access.prepost.PreAuthorize;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedPrincipals;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.moderation.application.port.in.ManageReportsUseCase;
import com.eypasoft.euframe.moderation.application.query.ReportView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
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
import java.util.Locale;

/** 举报中心（跨域）。SecurityConfig 已限 EDITOR。 */
@RestController
@PreAuthorize("hasRole('EDITOR')")
@RequestMapping("/api/v1/admin/reports")
@Validated
public class AdminReportController {

    private final ManageReportsUseCase reports;

    public AdminReportController(ManageReportsUseCase reports) {
        this.reports = reports;
    }

    @GetMapping(produces = "application/json")
    public ApiData<PageResult<ReportView.Item>> list(
            @RequestParam(required = false) @Size(max = 16) String status,
            @RequestParam(required = false) @Size(max = 16) String targetType,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size
    ) {
        return new ApiData<>(reports.list(status, targetType, page, size));
    }

    @GetMapping(value = "/summary", produces = "application/json")
    public ApiData<ReportView.Summary> summary() {
        return new ApiData<>(reports.summary());
    }

    @PostMapping(value = "/{id}/handle", produces = "application/json")
    public ApiData<String> handle(
            @PathVariable @Positive long id,
            @Valid @RequestBody HandleReportRequest request,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        long operatorId = AuthenticatedPrincipals.requireUserId(operator, "请先登录");
        ManageReportsUseCase.Resolution resolution = switch (request.action().trim().toLowerCase(Locale.ROOT)) {
            case "resolve" -> ManageReportsUseCase.Resolution.RESOLVED;
            case "dismiss" -> ManageReportsUseCase.Resolution.DISMISSED;
            default -> throw new BusinessException(400, "处置动作无效");
        };
        reports.handle(id, resolution, request.note(), operatorId);
        return new ApiData<>("举报处置成功");
    }

    record HandleReportRequest(
            @NotBlank @Size(max = 16) String action,
            @Size(max = 500) String note
    ) { }
}
