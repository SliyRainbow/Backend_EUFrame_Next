package com.eypasoft.euframe.user.decoration.application;

import com.eypasoft.euframe.user.decoration.domain.Purchase;
import com.eypasoft.euframe.user.ledger.domain.WalletAsset;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * 一次购买的结果。重试拿回的是第一次的这一份。
 *
 * @param expiresAt 买完之后的到期时刻，空为永久
 */
public record PurchaseReceipt(
        String purchaseNo, long itemId, WalletAsset paymentMethod,
        Long paidPoints, BigDecimal paidAmount, Instant expiresAt
) {

    static PurchaseReceipt of(Purchase purchase) {
        return new PurchaseReceipt(purchase.purchaseNo(), purchase.itemId(), purchase.charge().asset(),
                purchase.charge().points(), purchase.charge().amount(), purchase.expiresAt());
    }
}
