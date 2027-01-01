package com.eypasoft.euframe.commerce.order.application;

import com.eypasoft.euframe.commerce.order.application.CheckoutService.ConfirmedTotal;
import com.eypasoft.euframe.commerce.order.application.CheckoutService.Item;
import com.eypasoft.euframe.common.utils.Sha256;

import java.util.Comparator;
import java.util.List;

/** Includes the requested goods, destination and confirmed prices. Reordering inputs does not create a new intent. */
final class CheckoutFingerprint {
    private CheckoutFingerprint() { }

    static String of(List<Item> items, List<Long> cart, Long address, List<ConfirmedTotal> totals) {
        StringBuilder value = new StringBuilder("v1|address=").append(address);
        if (items != null && !items.isEmpty()) {
            items.stream().sorted(Comparator.comparingLong(Item::skuId).thenComparingInt(Item::quantity))
                    .forEach(item -> value.append("|sku=").append(item.skuId()).append('/').append(item.quantity()));
        }
        if (cart != null) {
            cart.stream().distinct().sorted().forEach(id -> value.append("|cart=").append(id));
        }
        if (totals != null) {
            value.append("|confirmed");
            totals.stream().sorted(Comparator.comparingLong(ConfirmedTotal::merchantId))
                    .forEach(total -> value.append('|').append(total.merchantId()).append('/')
                            .append(total.totalAmount().stripTrailingZeros()).append('/').append(total.totalPoints()));
        }
        return Sha256.hex(value.toString());
    }
}
