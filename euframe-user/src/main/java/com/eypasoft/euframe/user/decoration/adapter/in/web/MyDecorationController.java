package com.eypasoft.euframe.user.decoration.adapter.in.web;

import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedPrincipals;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.user.api.DecorationKind;
import com.eypasoft.euframe.user.decoration.application.Appearance;
import com.eypasoft.euframe.user.decoration.application.DecorationShopService;
import com.eypasoft.euframe.user.decoration.application.PurchaseReceipt;
import com.eypasoft.euframe.user.decoration.application.WardrobeItemView;
import com.eypasoft.euframe.user.decoration.application.WardrobeService;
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
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.List;

/**
 * 我的装扮：衣柜、购买、穿戴。全部要登录（{@code /api/v1/me/**}），只动当前用户自己的。
 *
 * <p>购买必须带 {@code Idempotency-Key} 头：网络重试、双击都带同一个键，只成交一次。
 * 还要带买家看到的价钱（confirmedPrice）：价格在这期间被改过就 409、不扣钱。</p>
 */
@RestController
@RequestMapping("/api/v1/me/decorations")
@Validated
public class MyDecorationController {

    private final WardrobeService wardrobe;
    private final DecorationShopService shop;

    public MyDecorationController(WardrobeService wardrobe, DecorationShopService shop) {
        this.wardrobe = wardrobe;
        this.shop = shop;
    }

    /** 我拥有的全部装扮，含已到期的。 */
    @GetMapping(produces = "application/json")
    public ApiData<List<WardrobeItemView>> wardrobe(@AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(wardrobe.wardrobeOf(AuthenticatedPrincipals.requireUserId(user, "decoration.login_required", "请先登录")));
    }

    @PostMapping(value = "/purchases", produces = "application/json")
    public ApiData<PurchaseReceipt> purchase(
            @RequestHeader(name = "Idempotency-Key") @NotBlank @Size(max = WalletCheckout.IDEMPOTENCY_KEY_MAX_LENGTH)
            String idempotencyKey,
            @Valid @RequestBody PurchaseRequest request,
            @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(shop.purchase(
                AuthenticatedPrincipals.requireUserId(user, "decoration.login_required", "请先登录"), new DecorationShopService.PurchaseCommand(
                request.itemId(), request.paymentMethod(), request.confirmedPrice(), idempotencyKey)));
    }

    /** 穿上一件，替下同一种的那件。返回穿好之后的样子。 */
    @PutMapping(value = "/equipped", produces = "application/json")
    public ApiData<Appearance> equip(@Valid @RequestBody EquipRequest request,
                                    @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(wardrobe.equip(AuthenticatedPrincipals.requireUserId(user, "decoration.login_required", "请先登录"), request.itemId()));
    }

    /** 卸下这一种。本来就没穿也算成功。 */
    @DeleteMapping(value = "/equipped/{kind}", produces = "application/json")
    public ApiData<Appearance> unequip(@PathVariable DecorationKind kind,
                                      @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(wardrobe.unequip(AuthenticatedPrincipals.requireUserId(user, "decoration.login_required", "请先登录"), kind));
    }
    /** @param confirmedPrice 买家看到的价钱：积分付是积分数，余额付是元 */
    record PurchaseRequest(
            @NotNull @Positive Long itemId,
            @NotNull WalletAsset paymentMethod,
            @NotNull @DecimalMin("0.01") @Digits(integer = 12, fraction = 2) BigDecimal confirmedPrice
    ) { }

    record EquipRequest(@NotNull @Positive Long itemId) { }
}
