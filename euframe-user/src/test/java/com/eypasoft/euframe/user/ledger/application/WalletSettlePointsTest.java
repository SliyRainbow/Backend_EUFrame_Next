package com.eypasoft.euframe.user.ledger.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.user.ledger.application.port.out.WalletPersistencePort;
import com.eypasoft.euframe.user.ledger.domain.WalletAsset;
import com.eypasoft.euframe.user.ledger.domain.WalletBalance;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** settlePoints：把买家为订单付出的积分记给店主，与其它积分入账同一套幂等协议。 */
class WalletSettlePointsTest {

    private static final long SHOPKEEPER = 31L;

    private final WalletPersistencePort storage = mock(WalletPersistencePort.class);
    private final UserWalletService service = new UserWalletService(storage);

    @BeforeEach
    void existingAccount() {
        when(storage.lockForUpdate(SHOPKEEPER)).thenReturn(Optional.of(new WalletBalance(new BigDecimal("0.00"), 10)));
    }

    @Test
    void settlingCreditsTheShopkeeperOnce() {
        service.settlePoints(SHOPKEEPER, 800L, "MERCHANT_SETTLEMENT", "SETTLE:202610010001", "商城订单结算");

        verify(storage).appendEntry(eq(SHOPKEEPER), argThat(movement -> movement.asset() == WalletAsset.POINTS
                        && movement.delta().compareTo(BigDecimal.valueOf(800)) == 0),
                eq("MERCHANT_SETTLEMENT"), eq("SETTLE:202610010001"), eq(null), eq("商城订单结算"));
    }

    @Test
    void replayingTheSameSettlementIsANoop() {
        when(storage.findChanges(SHOPKEEPER, "SETTLE:202610010001")).thenReturn(List.of(
                new WalletPersistencePort.RecordedChange(WalletAsset.POINTS, BigDecimal.valueOf(800),
                        BigDecimal.valueOf(810), "MERCHANT_SETTLEMENT", null, "商城订单结算")));

        service.settlePoints(SHOPKEEPER, 800L, "MERCHANT_SETTLEMENT", "SETTLE:202610010001", "商城订单结算");

        verify(storage, never()).appendEntry(anyLong(), any(), any(), any(), any(), any());
    }

    @Test
    void nothingIsSettledForZero() {
        assertThatThrownBy(() -> service.settlePoints(SHOPKEEPER, 0L, "MERCHANT_SETTLEMENT", "SETTLE:x", "结算"))
                .isInstanceOf(BusinessException.class);
        verify(storage, never()).save(anyLong(), any());
    }
}
