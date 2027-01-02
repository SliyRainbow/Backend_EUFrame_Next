package com.eypasoft.euframe.commerce.order.application;

import com.eypasoft.euframe.commerce.order.application.CheckoutService.ConfirmedTotal;
import com.eypasoft.euframe.commerce.order.application.CheckoutService.Item;
import com.eypasoft.euframe.common.utils.Sha256;

import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** Includes the requested goods, destination, confirmed prices and buyer notes. Reordering inputs does not create a new intent. */
final class CheckoutFingerprint {
    private CheckoutFingerprint() { }

    static String of(List<Item> items, List<Long> cart, Long address, List<ConfirmedTotal> totals) {
        return of(items, cart, address, totals, null);
    }

    static String of(List<Item> items, List<Long> cart, Long address, List<ConfirmedTotal> totals,
                     Map<Long, String> buyerNotes) {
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
        if (buyerNotes != null && !buyerNotes.isEmpty()) {
            value.append("|notes");
            buyerNotes.entrySet().stream()
                    .sorted(Map.Entry.comparingByKey())
                    .forEach(entry -> value.append('|').append(entry.getKey()).append('=')
                            .append(entry.getValue().length()).append(':').append(entry.getValue()));
        }
        return Sha256.hex(value.toString());
    }
}
