package com.eypasoft.euframe.user.decoration.domain;

import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 拥有与续费：限时的从到期与当前较晚者顺延，永久的不能再买，有效期攒不过上限；
 * 到期那一刻起就不能穿。
 */
class OwnedItemTest {

    private static final Instant NOW = Instant.parse("2026-10-04T08:00:00Z");

    @Test
    void theFirstPurchaseStartsNow() {
        assertThat(OwnedItem.grant(7L, 3L, 30, NOW).expiresAt()).isEqualTo(NOW.plus(Duration.ofDays(30)));
        OwnedItem forever = OwnedItem.grant(7L, 3L, null, NOW);
        assertThat(forever.isPermanent()).isTrue();
        assertThat(forever.acquiredAt()).isEqualTo(NOW);
    }

    @Test
    void aRenewalExtendsFromTheLaterOfExpiryAndNow() {
        OwnedItem running = OwnedItem.grant(7L, 3L, 30, NOW.minus(Duration.ofDays(10)));
        // 还剩 20 天：接着往后续
        assertThat(running.renew(30, NOW).expiresAt()).isEqualTo(NOW.plus(Duration.ofDays(50)));

        OwnedItem lapsed = OwnedItem.grant(7L, 3L, 30, NOW.minus(Duration.ofDays(40)));
        // 过期十天了：从现在起算，不把空档补回来
        OwnedItem renewed = lapsed.renew(30, NOW);
        assertThat(renewed.expiresAt()).isEqualTo(NOW.plus(Duration.ofDays(30)));
        assertThat(renewed.acquiredAt()).isEqualTo(lapsed.acquiredAt());
    }

    @Test
    void buyingThePermanentVersionMakesItPermanent() {
        assertThat(OwnedItem.grant(7L, 3L, 30, NOW).renew(null, NOW).isPermanent()).isTrue();
    }

    @Test
    void aPermanentItemCannotBeBoughtAgain() {
        assertThatThrownBy(() -> OwnedItem.grant(7L, 3L, null, NOW).renew(30, NOW))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(409);
                    assertThat(e.getMessageKey()).isEqualTo("decoration.already_owned");
                });
    }

    @Test
    void theRemainingTimeIsCapped() {
        OwnedItem nearlyFull = OwnedItem.grant(7L, 3L, 3600, NOW);
        assertThat(nearlyFull.renew(50, NOW).expiresAt()).isEqualTo(NOW.plus(OwnedItem.MAX_REMAINING));
        assertThatThrownBy(() -> nearlyFull.renew(51, NOW))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(409);
                    assertThat(e.getMessageKey()).isEqualTo("decoration.renewal_limit");
                });
    }

    @Test
    void itStopsBeingWearableTheMomentItExpires() {
        OwnedItem item = OwnedItem.grant(7L, 3L, 1, NOW);
        assertThat(item.isActive(NOW.plus(Duration.ofDays(1)).minusMillis(1))).isTrue();
        assertThat(item.isActive(NOW.plus(Duration.ofDays(1)))).isFalse();
        assertThat(OwnedItem.grant(7L, 3L, null, NOW).isActive(NOW.plus(Duration.ofDays(99999)))).isTrue();
    }
}
