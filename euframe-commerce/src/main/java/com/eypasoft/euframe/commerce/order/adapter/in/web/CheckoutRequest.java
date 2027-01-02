package com.eypasoft.euframe.commerce.order.adapter.in.web;

import com.eypasoft.euframe.commerce.order.application.CheckoutService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** Both HTTP contracts submit the same pricing and stock reservation command. */
public record CheckoutRequest(@Size(max = CheckoutService.MAX_LINES_PER_CHECKOUT) List<@NotNull @Valid Item> items,
                              @Size(max = CheckoutService.MAX_LINES_PER_CHECKOUT) List<@NotNull Long> cartItemIds, Long addressId,
                              @Size(max = CheckoutService.MAX_LINES_PER_CHECKOUT) List<@NotNull @Valid ConfirmedTotal> confirmedTotals,
                              @Size(max = CheckoutService.MAX_LINES_PER_CHECKOUT) Map<@NotNull Long, String> buyerNotes) {
    public CheckoutRequest(List<Item> items, List<Long> cartItemIds, Long addressId, List<ConfirmedTotal> confirmedTotals) {
        this(items, cartItemIds, addressId, confirmedTotals, null);
    }

    public record Item(@NotNull Long skuId, @Min(1) int quantity) { }
    public record ConfirmedTotal(@NotNull Long merchantId, @NotNull BigDecimal totalAmount, long totalPoints) { }

    static List<CheckoutService.Item> toItems(List<Item> items) {
        return items == null ? null : items.stream().map(item -> new CheckoutService.Item(item.skuId(), item.quantity())).toList();
    }

    List<CheckoutService.ConfirmedTotal> totals() {
        return confirmedTotals == null ? null : confirmedTotals.stream()
                .map(total -> new CheckoutService.ConfirmedTotal(total.merchantId(), total.totalAmount(), total.totalPoints())).toList();
    }
}
