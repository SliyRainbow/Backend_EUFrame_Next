package com.eypasoft.euframe.commerce.merchant.adapter.in.web;

import com.eypasoft.euframe.commerce.merchant.application.SpendDiscountService;
import com.eypasoft.euframe.commerce.merchant.domain.SpendDiscount;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * 店主设满减：几档「满 X 元减 Y 元」，可设活动起止。整份替换；改了只影响之后下的单。
 * 满减是卖价的一部分：暂停或关闭的店只能看不能改。
 */
@RestController
@RequestMapping("/api/commerce/merchant/spend-discount")
@Validated
public class MerchantSpendDiscountController {

    private final SpendDiscountService discounts;

    public MerchantSpendDiscountController(SpendDiscountService discounts) {
        this.discounts = discounts;
    }

    /** 没设时 data 为 null。 */
    @GetMapping
    public Result<SpendDiscount> mine(@AuthenticationPrincipal AuthenticatedUser user) {
        return Result.success(discounts.mine(requireLogin(user)).orElse(null));
    }

    @PutMapping
    public Result<SpendDiscount> save(@Valid @RequestBody SpendDiscountRequest request,
                                      @AuthenticationPrincipal AuthenticatedUser user) {
        return Result.success(discounts.save(requireLogin(user), request.toDiscount()));
    }

    @DeleteMapping
    public Result<Void> cancel(@AuthenticationPrincipal AuthenticatedUser user) {
        discounts.cancel(requireLogin(user));
        return Result.success(null);
    }

    private static long requireLogin(AuthenticatedUser user) {
        if (user == null || user.getId() == null) {
            throw new BusinessException(401, "commerce.merchant.login_required", "请先登录");
        }
        return user.getId();
    }

    /** 档数、金额范围是 {@link SpendDiscount} 的规则；这里只管格式。 */
    record SpendDiscountRequest(@NotNull @Size(max = SpendDiscount.MAX_TIERS) List<@Valid TierRequest> tiers,
                                Instant startsAt, Instant endsAt) {
        SpendDiscount toDiscount() {
            return new SpendDiscount(tiers.stream().map(TierRequest::toTier).toList(), startsAt, endsAt);
        }
    }

    record TierRequest(@NotNull BigDecimal threshold, @NotNull BigDecimal discount) {
        SpendDiscount.Tier toTier() {
            return new SpendDiscount.Tier(threshold, discount);
        }
    }
}
