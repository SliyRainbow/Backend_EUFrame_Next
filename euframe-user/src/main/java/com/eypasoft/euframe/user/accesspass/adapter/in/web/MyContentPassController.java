package com.eypasoft.euframe.user.accesspass.adapter.in.web;

import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedPrincipals;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.user.accesspass.application.ContentPassShopService;
import com.eypasoft.euframe.user.accesspass.application.PassOverview;
import com.eypasoft.euframe.user.accesspass.application.PassPurchaseReceipt;
import com.eypasoft.euframe.user.accesspass.application.PassPurchaseHistoryService;
import com.eypasoft.euframe.user.accesspass.application.port.out.PassPurchaseHistoryPort;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Max;
import org.springframework.web.bind.annotation.RequestParam;
import com.eypasoft.euframe.user.ledger.application.WalletCheckout;
import com.eypasoft.euframe.user.ledger.domain.WalletAsset;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;

/**
 * 我的内容通行证：现在的通行证、每一档在卖的套餐买下会怎样，以及购买。全部要登录（{@code /api/v1/me/**}），
 * 只作用于当前用户自己。
 *
 * <p>购买必须带 {@code Idempotency-Key} 头：网络重试、双击都带同一个键，只成交一次。还要带买家看到的价钱
 * （confirmedPrice）：价格在这期间被改过就 409、不扣钱。</p>
 */
@RestController
@RequestMapping("/api/v1/me/pass")
@Validated
public class MyContentPassController {

    private final ContentPassShopService shop;
    private final PassPurchaseHistoryService history;

    public MyContentPassController(ContentPassShopService shop, PassPurchaseHistoryService history) {
        this.shop = shop;
        this.history = history;
    }

    @GetMapping(value = "/purchases", produces = "application/json")
    public ApiData<PageResult<PassPurchaseHistoryPort.Purchase>> purchases(
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(60) int size,
            @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(history.listMine(
                AuthenticatedPrincipals.requireUserId(user, "content_pass.login_required", "请先登录"), new PageWindow(page - 1, size)));
    }

    @GetMapping(produces = "application/json")
    public ApiData<PassOverview> overview(@AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(shop.overviewOf(AuthenticatedPrincipals.requireUserId(user, "content_pass.login_required", "请先登录")));
    }

    @PostMapping(value = "/purchases", produces = "application/json")
    public ApiData<PassPurchaseReceipt> purchase(
            @RequestHeader(name = "Idempotency-Key") @NotBlank @Size(max = WalletCheckout.IDEMPOTENCY_KEY_MAX_LENGTH)
            String idempotencyKey,
            @Valid @RequestBody PurchaseRequest request,
            @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(shop.purchase(
                AuthenticatedPrincipals.requireUserId(user, "content_pass.login_required", "请先登录"), new ContentPassShopService.PurchaseCommand(
                request.planId(), request.paymentMethod(), request.confirmedPrice(),
                Boolean.TRUE.equals(request.acceptShorterPass()),
                Boolean.TRUE.equals(request.ageAttested()), idempotencyKey)));
    }
    /**
     * @param confirmedPrice    买家看到的价钱：积分付是积分数，余额付是元
     * @param acceptShorterPass 保留原请求协议，当前套餐不会缩短已有权益
     * @param ageAttested       买家声明已满18周岁，当前套餐必须为 true
     */
    record PurchaseRequest(
            @NotNull @Positive Long planId,
            @NotNull WalletAsset paymentMethod,
            @NotNull @DecimalMin("0.01") @Digits(integer = 12, fraction = 2) BigDecimal confirmedPrice,
            Boolean acceptShorterPass,
            Boolean ageAttested
    ) { }
}
