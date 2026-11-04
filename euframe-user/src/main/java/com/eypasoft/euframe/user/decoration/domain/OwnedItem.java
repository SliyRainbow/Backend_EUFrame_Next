package com.eypasoft.euframe.user.decoration.domain;

import com.eypasoft.euframe.common.exception.BusinessException;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * 一个人拥有的一件装扮。限时的到期后这条记录保留：再买一次从「到期时刻与当前较晚者」顺延，
 * 没过期就接着往后续；买到永久的就变成永久。
 *
 * @param acquiredAt 第一次得到的时刻，续费不改
 * @param expiresAt  到期时刻，空为永久
 */
public record OwnedItem(long userId, long itemId, Instant acquiredAt, Instant expiresAt) {

    /** 续费最多往后攒到距今这么久：防止手滑连买几十次，也让到期时刻始终是个有意义的日期。 */
    public static final Duration MAX_REMAINING = Duration.ofDays(CatalogItem.MAX_DURATION_DAYS);

    public OwnedItem {
        Objects.requireNonNull(acquiredAt, "acquiredAt");
        if (expiresAt != null && !expiresAt.isAfter(acquiredAt)) {
            throw new IllegalArgumentException("expiresAt must be after acquiredAt");
        }
    }

    /** 第一次买到。 */
    public static OwnedItem grant(long userId, long itemId, Integer durationDays, Instant now) {
        return new OwnedItem(userId, itemId, now, expiryAfter(now, durationDays));
    }

    public boolean isPermanent() {
        return expiresAt == null;
    }

    /** 现在还能不能穿：永久的一直能，限时的到期那一刻起就不能。 */
    public boolean isActive(Instant now) {
        return expiresAt == null || expiresAt.isAfter(now);
    }

    /**
     * 再买一次。永久拥有的不能再买（409）；续完离到期超过 {@link #MAX_REMAINING} 的也不卖（409），
     * 等用掉一些再续。
     */
    public OwnedItem renew(Integer durationDays, Instant now) {
        if (isPermanent()) {
            throw new BusinessException(409, "decoration.already_owned", "你已永久拥有这件装扮");
        }
        Instant renewed = expiryAfter(expiresAt.isAfter(now) ? expiresAt : now, durationDays);
        if (renewed != null && renewed.isAfter(now.plus(MAX_REMAINING))) {
            throw new BusinessException(409, "decoration.renewal_limit",
                    "有效期最多攒到 " + MAX_REMAINING.toDays() + " 天，等用掉一些再续");
        }
        return new OwnedItem(userId, itemId, acquiredAt, renewed);
    }

    private static Instant expiryAfter(Instant from, Integer durationDays) {
        return durationDays == null ? null : from.plus(Duration.ofDays(durationDays));
    }
}
