package com.eypasoft.euframe.commerce.product.adapter.in.web;

import com.eypasoft.euframe.commerce.product.application.ProductDiscountService;
import com.eypasoft.euframe.commerce.product.domain.ProductDiscount;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * 店主维护商品折扣，支持限时活动和长期活动。一件商品一项，整份替换；删除即取消活动。
 * 与改商品同一规则：暂停、关闭的店只能看不能改。
 */
@RestController
@RequestMapping("/api/v1/commerce/merchant/products/{productId}/discount")
@Validated
public class MerchantProductDiscountController {

    private final ProductDiscountService discounts;

    public MerchantProductDiscountController(ProductDiscountService discounts) {
        this.discounts = discounts;
    }

    /** 没设时 data 为 null（含还没开始、已经过期的都会返回）。 */
    @GetMapping(produces = "application/json")
    public ApiData<ProductDiscount> get(@PathVariable long productId, @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(discounts.mine(requireLogin(user), productId).orElse(null));
    }

    @PutMapping(produces = "application/json")
    public ApiData<ProductDiscount> save(@PathVariable long productId, @Valid @RequestBody ProductDiscountRequest request,
                                  @AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(discounts.save(requireLogin(user), productId, request.name(), request.rate(), request.startsAt(),
                request.endsAt()));
    }

    @DeleteMapping(produces = "application/json")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancel(@PathVariable long productId, @AuthenticationPrincipal AuthenticatedUser user) {
        discounts.cancel(requireLogin(user), productId);
    }

    private static long requireLogin(AuthenticatedUser user) {
        if (user == null || user.getId() == null) {
            throw new BusinessException(401, "commerce.product.login_required", "请先登录");
        }
        return user.getId();
    }

    /** 折扣范围、时长上限是 {@link ProductDiscount} 的规则；这里只管格式。 */
    record ProductDiscountRequest(@Size(max = ProductDiscount.NAME_MAX_LENGTH) String name,
                                  @NotNull BigDecimal rate, @NotNull Instant startsAt, Instant endsAt) { }
}
