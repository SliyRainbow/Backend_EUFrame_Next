package com.eypasoft.euframe.commerce.product.adapter.in.web;

import com.eypasoft.euframe.commerce.product.application.FlashSaleService;
import com.eypasoft.euframe.commerce.product.domain.FlashSale;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.Result;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * 店主给自己的商品设限时折扣：打几折、从什么时候到什么时候。一件商品一个，整份替换；删掉即提前结束。
 * 与改商品同一规则：暂停、关闭的店只能看不能改。
 */
@RestController
@RequestMapping("/api/commerce/merchant/products/{productId}/flash-sale")
@Validated
public class MerchantFlashSaleController {

    private final FlashSaleService flashSales;

    public MerchantFlashSaleController(FlashSaleService flashSales) {
        this.flashSales = flashSales;
    }

    /** 没设时 data 为 null（含还没开始、已经过期的都会返回）。 */
    @GetMapping
    public Result<FlashSale> get(@PathVariable long productId, @AuthenticationPrincipal AuthenticatedUser user) {
        return Result.success(flashSales.mine(requireLogin(user), productId).orElse(null));
    }

    @PutMapping
    public Result<FlashSale> save(@PathVariable long productId, @Valid @RequestBody FlashSaleRequest request,
                                  @AuthenticationPrincipal AuthenticatedUser user) {
        return Result.success(flashSales.save(requireLogin(user), productId, request.rate(), request.startsAt(),
                request.endsAt()));
    }

    @DeleteMapping
    public Result<Void> cancel(@PathVariable long productId, @AuthenticationPrincipal AuthenticatedUser user) {
        flashSales.cancel(requireLogin(user), productId);
        return Result.success(null);
    }

    private static long requireLogin(AuthenticatedUser user) {
        if (user == null || user.getId() == null) {
            throw new BusinessException(401, "commerce.product.login_required", "请先登录");
        }
        return user.getId();
    }

    /** 折扣范围、时长上限是 {@link FlashSale} 的规则；这里只管格式。 */
    record FlashSaleRequest(@NotNull BigDecimal rate, @NotNull Instant startsAt, @NotNull Instant endsAt) { }
}
