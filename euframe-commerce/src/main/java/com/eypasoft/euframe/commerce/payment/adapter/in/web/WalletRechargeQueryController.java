package com.eypasoft.euframe.commerce.payment.adapter.in.web;

import com.eypasoft.euframe.commerce.payment.application.WalletRechargeQueryService;
import com.eypasoft.euframe.commerce.payment.application.port.out.WalletRechargeHistoryPort;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/commerce/payments/recharges")
@Validated
public class WalletRechargeQueryController {
    private final WalletRechargeQueryService queries;

    public WalletRechargeQueryController(WalletRechargeQueryService queries) {
        this.queries = queries;
    }

    @GetMapping(produces = "application/json")
    public ApiData<PageResult<WalletRechargeHistoryPort.Recharge>> list(
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(60) int size,
            @AuthenticationPrincipal AuthenticatedUser user) {
        if (user == null || user.getId() == null) throw new BusinessException(401, "commerce.payment.login_required", "请先登录");
        return new ApiData<>(queries.listMine(user.getId(), new PageWindow(page - 1, size)));
    }
}
