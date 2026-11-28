package com.eypasoft.euframe.commerce.merchant.domain;

import com.eypasoft.euframe.commerce.domain.MerchantStatus;
import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MerchantTest {

    private static Merchant shop(MerchantStatus status) {
        return new Merchant(11L, 31L, "周边小铺", null, null, status, "STANDARD");
    }

    // ------------------------------------------------------------------
    // 平台处置：状态
    // ------------------------------------------------------------------

    @Test
    void suspendingAndReactivatingAreInverseAndClosingIsFinal() {
        Merchant suspended = shop(MerchantStatus.ACTIVE).withStatus(MerchantStatus.SUSPENDED);
        assertThat(suspended.status()).isEqualTo(MerchantStatus.SUSPENDED);
        assertThat(suspended.withStatus(MerchantStatus.ACTIVE).status()).isEqualTo(MerchantStatus.ACTIVE);

        Merchant closed = suspended.withStatus(MerchantStatus.CLOSED);
        // 关了就不再变：恢复与再关一次都不行
        assertThatThrownBy(() -> closed.withStatus(MerchantStatus.ACTIVE))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getStatus()).isEqualTo(409));
        assertThatThrownBy(() -> closed.withStatus(MerchantStatus.CLOSED)).isInstanceOf(BusinessException.class);
    }

    @Test
    void aShopCannotBeMovedToTheStateItIsAlreadyIn() {
        assertThatThrownBy(() -> shop(MerchantStatus.ACTIVE).withStatus(MerchantStatus.ACTIVE))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> shop(MerchantStatus.SUSPENDED).withStatus(MerchantStatus.SUSPENDED))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void aSuspendedShopStopsSellingButStillFulfilsWhatWasPaidFor() {
        Merchant suspended = shop(MerchantStatus.SUSPENDED);

        // 不再接新单
        assertThatThrownBy(() -> suspended.requireCanSellTo(21L))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getStatus()).isEqualTo(409));
        assertThat(suspended.isActive()).isFalse();
        // 买家已经付了款的单仍要发出去；关了的店才不行
        assertThat(suspended.canFulfilOrders()).isTrue();
        assertThat(shop(MerchantStatus.CLOSED).canFulfilOrders()).isFalse();
    }

    // ------------------------------------------------------------------
    // 平台处置：分级
    // ------------------------------------------------------------------

    @Test
    void theTierChangesButNothingElseDoes() {
        Merchant premium = shop(MerchantStatus.SUSPENDED).withTier("PREMIUM");

        assertThat(premium.tierCode()).isEqualTo("PREMIUM");
        assertThat(premium.status()).isEqualTo(MerchantStatus.SUSPENDED);
        assertThat(premium.displayName()).isEqualTo("周边小铺");
    }

    @Test
    void aClosedShopOrAnUnchangedTierIsRejected() {
        assertThatThrownBy(() -> shop(MerchantStatus.CLOSED).withTier("PREMIUM"))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getStatus()).isEqualTo(409));
        assertThatThrownBy(() -> shop(MerchantStatus.ACTIVE).withTier("STANDARD"))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getStatus()).isEqualTo(400));
    }

    // ------------------------------------------------------------------
    // 处置记录
    // ------------------------------------------------------------------

    @Test
    void suspendingOrClosingNeedsAReasonTheShopkeeperCanRead() {
        assertThatThrownBy(() -> MerchantEvent.of(11L, MerchantEvent.Action.SUSPEND, "ACTIVE", "SUSPENDED", 1L, "  "))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("原因");
        assertThatThrownBy(() -> MerchantEvent.of(11L, MerchantEvent.Action.CLOSE, "ACTIVE", "CLOSED", 1L, null))
                .isInstanceOf(BusinessException.class);
        // 恢复与调分级的原因可空；空白一律当作没写
        assertThat(MerchantEvent.of(11L, MerchantEvent.Action.REACTIVATE, "SUSPENDED", "ACTIVE", 1L, " ").reason())
                .isNull();
        assertThat(MerchantEvent.of(11L, MerchantEvent.Action.SUSPEND, "ACTIVE", "SUSPENDED", 1L, " 售假 ").reason())
                .isEqualTo("售假");
    }

    @Test
    void anOverlongReasonIsRejected() {
        assertThatThrownBy(() -> MerchantEvent.of(11L, MerchantEvent.Action.SUSPEND, "ACTIVE", "SUSPENDED", 1L,
                "x".repeat(MerchantEvent.REASON_MAX_LENGTH + 1)))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getStatus()).isEqualTo(400));
    }
}
