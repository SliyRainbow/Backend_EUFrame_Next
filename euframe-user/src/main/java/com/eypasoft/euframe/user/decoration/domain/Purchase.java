package com.eypasoft.euframe.user.decoration.domain;

import com.eypasoft.euframe.user.ledger.domain.WalletAsset;
import com.eypasoft.euframe.user.ledger.domain.WalletCharge;

import java.time.Instant;
import java.util.Objects;

/**
 * 一次购买：对账凭证，只增不改。
 *
 * @param purchaseNo     钱包流水的幂等键，也是给用户看的单号
 * @param durationDays   这次买到的天数（空为永久），成交时的快照
 * @param expiresAt      买完之后的到期时刻（空为永久），成交时的快照
 * @param idempotencyKey 用户这次请求带的 Idempotency-Key：同一个键只成交一次
 */
public record Purchase(
        long id, String purchaseNo, long userId, long itemId, WalletCharge charge,
        Integer durationDays, Instant expiresAt, String idempotencyKey, Instant createdAt
) {

    public static final long UNSAVED_ID = 0L;

    public Purchase {
        Objects.requireNonNull(purchaseNo, "purchaseNo");
        Objects.requireNonNull(charge, "charge");
        Objects.requireNonNull(idempotencyKey, "idempotencyKey");
        Objects.requireNonNull(createdAt, "createdAt");
    }

    /** 记下一次成交：付了多少、买到多久、买完到什么时候。 */
    public static Purchase of(String purchaseNo, CatalogItem item, OwnedItem result, WalletCharge charge,
                              String idempotencyKey, Instant now) {
        return new Purchase(UNSAVED_ID, purchaseNo, result.userId(), item.id(), charge,
                item.durationDays(), result.expiresAt(), idempotencyKey, now);
    }

    /** 同一个幂等键又来了一次：同一件装扮、同一种付法才是重试，否则是键被挪用了。 */
    public boolean isSameRequest(long requestedItemId, WalletAsset requestedMethod) {
        return itemId == requestedItemId && charge.asset() == requestedMethod;
    }
}
