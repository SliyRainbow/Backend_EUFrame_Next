package com.eypasoft.euframe.admin.controller;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedPrincipals;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.moderation.application.port.in.ManageSanctionAppealsUseCase;
import com.eypasoft.euframe.moderation.application.port.in.ManageSanctionAppealsUseCase.Decision;
import com.eypasoft.euframe.moderation.application.query.SanctionAppealView;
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

/** 管理端处罚申诉审核队列。SecurityConfig 已限 EDITOR。 */
@RestController
@PreAuthorize("hasRole('EDITOR')")
@RequestMapping("/api/v1/admin/moderation/appeals")
@Validated
public class AdminModerationAppealController {

    private final ManageSanctionAppealsUseCase appeals;

    public AdminModerationAppealController(ManageSanctionAppealsUseCase appeals) {
        this.appeals = appeals;
    }

    @GetMapping(produces = "application/json")
    public ApiData<PageResult<SanctionAppealView.AdminAppealItem>> listAppeals(
            @RequestParam(required = false) @Size(max = 16) String status,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size
    ) {
        return new ApiData<>(appeals.listAppeals(status, page, size));
    }

    @PostMapping(value = "/{appealId}/handle", produces = "application/json")
    public ApiData<SanctionAppealView.AdminAppealItem> handleAppeal(
            @PathVariable @Positive long appealId,
            @Valid @RequestBody HandleAppealRequest request,
            @AuthenticationPrincipal AuthenticatedUser operator
    ) {
        long operatorId = AuthenticatedPrincipals.requirePositiveUserId(operator, "请先登录");
        Decision decision = parseDecision(request.decision());
        boolean liftSanction = decision == Decision.APPROVED
                && (request.liftSanction() == null || request.liftSanction());
        return new ApiData<>(appeals.handleAppeal(appealId, decision, request.reviewNote(), liftSanction, operatorId));
    }

    private static Decision parseDecision(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BusinessException(400, "审核结论无效");
        }
        return switch (raw.trim().toUpperCase(Locale.ROOT)) {
            case "APPROVE", "APPROVED" -> Decision.APPROVED;
            case "REJECT", "REJECTED" -> Decision.REJECTED;
            default -> throw new BusinessException(400, "审核结论无效");
        };
    }

    record HandleAppealRequest(
            @NotBlank @Size(max = 16) String decision,
            @Size(max = 500) String reviewNote,
            Boolean liftSanction
    ) { }
}
