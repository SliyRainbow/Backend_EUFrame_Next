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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** debitPoints 的用例协议：行锁、幂等回放、键冲突、余额不足。 */
class WalletDebitPointsTest {

    private static final long USER = 42L;

    private final WalletPersistencePort storage = mock(WalletPersistencePort.class);
    private final UserWalletService service = new UserWalletService(storage);

    @BeforeEach
    void existingAccount() {
        when(storage.lockForUpdate(USER)).thenReturn(Optional.of(new WalletBalance(new BigDecimal("0.00"), 100)));
    }

    @Test
    void debitDeductsPointsAndAppendsANegativeEntry() {
        service.debitPoints(USER, 40L, "ORDER_PAYMENT", "ORDER:20260920001", "商城订单");

        // 扣减以负差额入账：流水里是一笔 -40，余额 100 → 60
        verify(storage).appendEntry(eq(USER),
                org.mockito.ArgumentMatchers.argThat(movement ->
                        movement.asset() == WalletAsset.POINTS
                                && movement.delta().compareTo(BigDecimal.valueOf(-40)) == 0
                                && movement.after().compareTo(BigDecimal.valueOf(60)) == 0),
                eq("ORDER_PAYMENT"), eq("ORDER:20260920001"), eq(null), eq("商城订单"));
        verify(storage).save(eq(USER), org.mockito.ArgumentMatchers.argThat(
                (WalletBalance balance) -> balance.points() == 60));
    }

    @Test
    void debitBeyondTheBalanceIsA400NotA500() {
        // 余额不足是买家输得起的错误（400），不是服务故障（500）
        assertThatThrownBy(() -> service.debitPoints(USER, 101L, "ORDER_PAYMENT", "ORDER:x", "商城订单"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("积分余额不足");
        verify(storage, never()).save(anyLong(), any());
    }

    @Test
    void replayingTheSameDebitIsANoop() {
        when(storage.findChanges(USER, "ORDER:20260920001")).thenReturn(List.of(
                new WalletPersistencePort.RecordedChange(WalletAsset.POINTS, BigDecimal.valueOf(-40),
                        BigDecimal.valueOf(60), "ORDER_PAYMENT", null, "商城订单")));

        service.debitPoints(USER, 40L, "ORDER_PAYMENT", "ORDER:20260920001", "商城订单");

        // 支付重试带着同一个键回来：已入账的直接视为成功，不产生第二条流水
        verify(storage, never()).appendEntry(anyLong(), any(), any(), any(), any(), any());
        verify(storage, never()).save(anyLong(), any());
    }

    @Test
    void theSameKeyUsedByADifferentRequestIsA409() {
        when(storage.findChanges(USER, "ORDER:20260920001")).thenReturn(List.of(
                new WalletPersistencePort.RecordedChange(WalletAsset.POINTS, BigDecimal.valueOf(-40),
                        BigDecimal.valueOf(60), "ORDER_PAYMENT", null, "商城订单")));

        // 同一个键换了金额：这不是重试，是键被另一笔请求占用了
        assertThatThrownBy(() -> service.debitPoints(USER, 41L, "ORDER_PAYMENT", "ORDER:20260920001", "商城订单"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("幂等键");
    }

    @Test
    void aNonPositiveDebitIsRejectedAtTheUseCaseBoundary() {
        assertThatThrownBy(() -> service.debitPoints(USER, 0L, "ORDER_PAYMENT", "ORDER:x", "商城订单"))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.debitPoints(USER, -5L, "ORDER_PAYMENT", "ORDER:x", "商城订单"))
                .isInstanceOf(BusinessException.class);
        verify(storage, never()).save(anyLong(), any());
    }
}
