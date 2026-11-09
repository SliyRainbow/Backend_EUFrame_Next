package com.eypasoft.euframe.user.accesspass.domain;

import com.eypasoft.euframe.user.ledger.domain.WalletAsset;
import com.eypasoft.euframe.user.ledger.domain.WalletCharge;

import java.time.Instant;
import java.util.Objects;

/**
 * 一次购买：对账凭证，只增不改。套餐之后可以改价、改时长，所以成交时的分级、天数、实付、
 * 这次对通行证做了什么与买完后的到期时刻都记在这里。
 *
 * @param purchaseNo     钱包流水的幂等键，也是给用户看的单号
 * @param durationDays   这次买到的天数，空为永久
 * @param expiresAt      买完之后通行证的到期时刻，空为永久
 * @param ageAttested    买家是否声明已满 18 周岁；成人指导及以上必须是 true
 * @param idempotencyKey 用户这次请求带的 Idempotency-Key：同一个键只成交一次
 */
public record PassPurchase(
        long id, String purchaseNo, long userId, long planId, String planName, PassRating rating, Integer durationDays,
        WalletCharge charge, PassChange change, Instant expiresAt, boolean ageAttested,
        String idempotencyKey, Instant createdAt
) {

    public static final long UNSAVED_ID = 0L;

    public PassPurchase {
        Objects.requireNonNull(purchaseNo, "purchaseNo");
        if (planId <= 0) throw new IllegalArgumentException("purchase requires a plan");
        if (planName == null || planName.isBlank() || planName.length() > 80) {
            throw new IllegalArgumentException("purchase requires a plan name snapshot");
        }
        Objects.requireNonNull(rating, "rating");
        Objects.requireNonNull(charge, "charge");
        Objects.requireNonNull(change, "change");
        Objects.requireNonNull(idempotencyKey, "idempotencyKey");
        Objects.requireNonNull(createdAt, "createdAt");
        if (rating.adultsOnly() && !ageAttested) {
            throw new IllegalArgumentException(rating + " is sold only to buyers who attest they are adults");
        }
    }

    /** 记下一次成交：哪一档、付了多少、做了什么、买完到什么时候。 */
    public static PassPurchase of(String purchaseNo, long userId, PassPlan plan, WalletCharge charge,
                                  PlanOutcome.Available outcome, boolean ageAttested, String idempotencyKey, Instant now) {
        return new PassPurchase(UNSAVED_ID, purchaseNo, userId, plan.id(), plan.name(), plan.rating(), plan.durationDays(), charge,
                outcome.change(), outcome.expiresAt(), ageAttested, idempotencyKey, now);
    }

    /** 同一个幂等键又来了一次：同一档、同一种付法才是重试，否则是键被挪用了。 */
    public boolean isSameRequest(long requestedPlanId, WalletAsset requestedMethod) {
        return planId == requestedPlanId && charge.asset() == requestedMethod;
    }
}
