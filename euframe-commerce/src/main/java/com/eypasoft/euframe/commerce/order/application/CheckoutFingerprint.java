package com.eypasoft.euframe.commerce.order.application;

import com.eypasoft.euframe.commerce.order.application.CheckoutService.ConfirmedTotal;
import com.eypasoft.euframe.commerce.order.application.CheckoutService.Item;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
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
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }
}
