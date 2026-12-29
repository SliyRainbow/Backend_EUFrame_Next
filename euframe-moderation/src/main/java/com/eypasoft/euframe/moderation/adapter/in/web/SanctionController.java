package com.eypasoft.euframe.moderation.adapter.in.web;

import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedPrincipals;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.moderation.application.port.in.ManageSanctionAppealsUseCase;
import com.eypasoft.euframe.moderation.application.query.SanctionAppealView;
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

import java.util.List;

/** 用户侧处罚记录查询与申诉入口。 */
@RestController
@RequestMapping("/api/v1/moderation/sanctions")
@Validated
public class SanctionController {

    private final ManageSanctionAppealsUseCase appeals;

    public SanctionController(ManageSanctionAppealsUseCase appeals) {
        this.appeals = appeals;
    }

    @GetMapping(value = "/mine", produces = "application/json")
    public ApiData<List<SanctionAppealView.MySanctionItem>> mySanctions(
            @RequestParam(defaultValue = "50") @Min(1) @Max(50) int limit,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        long userId = AuthenticatedPrincipals.requireUserId(user, "请先登录");
        return new ApiData<>(appeals.listMySanctions(userId, limit));
    }

    @PostMapping(value = "/{sanctionId}/appeal", produces = "application/json")
    public ApiData<SanctionAppealView.MyAppealItem> submitAppeal(
            @PathVariable @Positive long sanctionId,
            @Valid @RequestBody SubmitAppealRequest request,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        long userId = AuthenticatedPrincipals.requireUserId(user, "请先登录");
        return new ApiData<>(appeals.submitAppeal(userId, sanctionId, request.reason()));
    }

    record SubmitAppealRequest(
            @NotBlank @Size(max = 500) String reason
    ) { }
}
