package com.eypasoft.euframe.commerce.order.adapter.in.web;

import com.eypasoft.euframe.commerce.order.domain.OrderLine;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.order.application.CheckoutService;
import com.eypasoft.euframe.commerce.shared.adapter.in.web.CommerceRateGuard;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/checkouts")
public class CheckoutController {
    private final CheckoutService checkout;
    private final CommerceRateGuard rate;

    public CheckoutController(CheckoutService checkout, CommerceRateGuard rate) {
        this.checkout = checkout;
        this.rate = rate;
    }

    /** Receipt for the created batch; shipping addresses and account details are read separately by the buyer. */
    public record Receipt(String id, String orderNo, String merchantId, OrderStatus status, String totalAmount, String currency,
                          String totalPoints, boolean cashPayable, boolean pointsPayable) {
        static Receipt of(ShopOrder order) {
            var lines = order.lines();
            return new Receipt(Long.toString(order.id()), order.orderNo(), Long.toString(order.merchantId()), order.status(),
                    order.totalAmount().toPlainString(), "CNY", Long.toString(order.totalPoints()),
                    !lines.isEmpty() && lines.stream().allMatch(OrderLine::payableByCash),
                    !lines.isEmpty() && lines.stream().allMatch(OrderLine::payableByPoints));
        }
    }

    @PostMapping(produces = "application/json")
    public ApiData<List<Receipt>> create(@AuthenticationPrincipal AuthenticatedUser buyer, @Valid @RequestBody CheckoutRequest request,
                                           @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 80) String requestKey) {
        if (request.confirmedTotals() == null || request.confirmedTotals().isEmpty()) {
            throw new BusinessException(400, "commerce.order.confirmation_required", "请先确认各店订单报价");
        }
        rate.beforeCheckout(buyer.getId());
        return new ApiData<>(checkout.checkout(buyer.getId(), CheckoutRequest.toItems(request.items()), request.cartItemIds(),
                request.addressId(), requestKey, request.totals()).stream().map(Receipt::of).toList());
    }
}
