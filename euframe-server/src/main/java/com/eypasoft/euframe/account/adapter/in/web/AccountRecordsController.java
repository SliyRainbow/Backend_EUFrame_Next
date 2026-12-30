package com.eypasoft.euframe.account.adapter.in.web;

import com.eypasoft.euframe.account.application.AccountOrderView;
import com.eypasoft.euframe.account.application.AccountRecordsService;
import com.eypasoft.euframe.account.application.WalletRecordView;
import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedPrincipals;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/me")
@PreAuthorize("isAuthenticated()")
@Validated
public class AccountRecordsController {
    private final AccountRecordsService records;

    public AccountRecordsController(AccountRecordsService records) { this.records = records; }

    @GetMapping(value = "/orders", produces = "application/json")
    public ApiData<PageResult<AccountOrderView>> orders(@AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(60) int size,
            @RequestParam(required = false) OrderStatus status,
            @RequestParam(required = false) @Size(max = 80) String keyword) {
        return new ApiData<>(records.orders(
                AuthenticatedPrincipals.requireUserId(user, "请先登录"), status, keyword, new PageWindow(page - 1, size)));
    }

    @GetMapping(value = "/wallet/records", produces = "application/json")
    public ApiData<PageResult<WalletRecordView>> wallet(@AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(60) int size,
            @RequestParam(defaultValue = "BALANCE") String type) {
        return new ApiData<>(records.wallet(AuthenticatedPrincipals.requireUserId(user, "请先登录"), type, new PageWindow(page - 1, size)));
    }
}
