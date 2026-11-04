package com.eypasoft.euframe.user.accesspass.application;

import com.eypasoft.euframe.user.accesspass.domain.PassChange;
import com.eypasoft.euframe.user.accesspass.domain.PassPurchase;
import com.eypasoft.euframe.user.accesspass.domain.PassRating;
import com.eypasoft.euframe.user.ledger.domain.WalletAsset;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * 一次购买的结果。重试拿回的是第一次的这一份。
 *
 * @param expiresAt 买完之后通行证的到期时刻，空为永久
 */
public record PassPurchaseReceipt(
        String purchaseNo, long planId, PassRating rating, PassChange change, WalletAsset paymentMethod,
        Long paidPoints, BigDecimal paidAmount, Instant expiresAt
) {

    static PassPurchaseReceipt of(PassPurchase purchase) {
        return new PassPurchaseReceipt(purchase.purchaseNo(), purchase.planId(), purchase.rating(), purchase.change(),
                purchase.charge().asset(), purchase.charge().points(), purchase.charge().amount(), purchase.expiresAt());
    }
}
