package com.eypasoft.euframe.commerce.merchant.adapter.in.web;

import com.eypasoft.euframe.commerce.merchant.application.MerchantShippingService;
import com.eypasoft.euframe.commerce.merchant.domain.ShippingPolicy;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;

/**
 * 店主设置运费：现金与积分各一个价、各自的包邮门槛。整份替换；改了只影响之后下的单。
 * 运费是卖价的一部分：暂停或关闭的店只能看不能改（与改商品同一规则）。
 */
@RestController
@RequestMapping("/api/commerce/merchant/shipping-policy")
@Validated
public class MerchantShippingController {

    private final MerchantShippingService shipping;

    public MerchantShippingController(MerchantShippingService shipping) {
        this.shipping = shipping;
    }

    @GetMapping
    public Result<ShippingPolicy> mine(@AuthenticationPrincipal AuthenticatedUser user) {
        return Result.success(shipping.mine(requireLogin(user)));
    }

    @PutMapping
    public Result<ShippingPolicy> save(@Valid @RequestBody ShippingPolicyRequest request,
                                       @AuthenticationPrincipal AuthenticatedUser user) {
        return Result.success(shipping.save(requireLogin(user), request.toPolicy()));
    }

    private static long requireLogin(AuthenticatedUser user) {
        if (user == null || user.getId() == null) {
            throw new BusinessException(401, "commerce.merchant.login_required", "请先登录");
        }
        return user.getId();
    }

    /** 取值范围、小数位是 {@link ShippingPolicy} 的规则；这里只管格式（金额收字符串或数字）。 */
    record ShippingPolicyRequest(@NotNull BigDecimal feeAmount, @NotNull Long feePoints, BigDecimal freeOverAmount,
                                 Long freeOverPoints) {
        ShippingPolicy toPolicy() {
            return new ShippingPolicy(feeAmount, feePoints, freeOverAmount, freeOverPoints);
        }
    }
}
