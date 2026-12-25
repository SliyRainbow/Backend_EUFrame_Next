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

/** debitBalance / creditBalance 的用例协议：与积分同一套行锁 + 幂等回放 + 键冲突。 */
class WalletDebitBalanceTest {

    private static final long USER = 42L;

    private final WalletPersistencePort storage = mock(WalletPersistencePort.class);
    private final UserWalletService service = new UserWalletService(storage);

    @BeforeEach
    void existingAccount() {
        when(storage.lockForUpdate(USER))
                .thenReturn(Optional.of(new WalletBalance(new BigDecimal("100.00"), 0)));
    }

    @Test
    void debitBalanceDeductsAndAppendsANegativeEntry() {
        service.debitBalance(USER, new BigDecimal("39.90"), "ORDER_PAYMENT", "ORDER:x", "商城订单");

        verify(storage).appendEntry(eq(USER),
                org.mockito.ArgumentMatchers.argThat(movement ->
                        movement.asset() == WalletAsset.BALANCE
                                && movement.delta().compareTo(new BigDecimal("-39.90")) == 0
                                && movement.after().compareTo(new BigDecimal("60.10")) == 0),
                eq("ORDER_PAYMENT"), eq("ORDER:x"), eq(null), eq("商城订单"));
        verify(storage).save(eq(USER), org.mockito.ArgumentMatchers.argThat(
                (WalletBalance balance) -> balance.balance().compareTo(new BigDecimal("60.10")) == 0));
    }

    @Test
    void creditBalanceAddsAndAppendsAPositiveEntry() {
        service.creditBalance(USER, new BigDecimal("50.00"), "WALLET_RECHARGE", "R20260920xx", "账户充值");

        verify(storage).appendEntry(eq(USER),
                org.mockito.ArgumentMatchers.argThat(movement ->
                        movement.asset() == WalletAsset.BALANCE
                                && movement.delta().compareTo(new BigDecimal("50.00")) == 0),
                eq("WALLET_RECHARGE"), eq("R20260920xx"), eq(null), eq("账户充值"));
    }

    @Test
    void debitBeyondTheBalanceIsA400NotA500() {
        // 余额不足是买家输得起的错误（400），直接透传，不是服务故障
        assertThatThrownBy(() -> service.debitBalance(USER, new BigDecimal("100.01"),
                "ORDER_PAYMENT", "ORDER:x", "商城订单"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("余额不足");
        verify(storage, never()).save(anyLong(), any());
    }

    @Test
    void replayingTheSameDebitOrCreditIsANoop() {
        when(storage.findChanges(USER, "ORDER:x")).thenReturn(List.of(
                new WalletPersistencePort.RecordedChange(WalletAsset.BALANCE, new BigDecimal("-39.90"),
                        new BigDecimal("60.10"), "ORDER_PAYMENT", null, "商城订单")));

        service.debitBalance(USER, new BigDecimal("39.90"), "ORDER_PAYMENT", "ORDER:x", "商城订单");

        verify(storage, never()).appendEntry(anyLong(), any(), any(), any(), any(), any());
        verify(storage, never()).save(anyLong(), any());
    }

    @Test
    void theSameKeyUsedByADifferentAmountIsA409() {
        when(storage.findChanges(USER, "R20260920xx")).thenReturn(List.of(
                new WalletPersistencePort.RecordedChange(WalletAsset.BALANCE, new BigDecimal("50.00"),
                        new BigDecimal("150.00"), "WALLET_RECHARGE", null, "账户充值")));

        // 同一个充值单号换了金额：这不是重试，是键被另一笔请求占用了
        assertThatThrownBy(() -> service.creditBalance(USER, new BigDecimal("60.00"),
                "WALLET_RECHARGE", "R20260920xx", "账户充值"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("幂等键");
    }

    @Test
    void aNonPositiveAmountIsRejectedAtTheUseCaseBoundary() {
        assertThatThrownBy(() -> service.debitBalance(USER, BigDecimal.ZERO, "ORDER_PAYMENT", "ORDER:x", "商城订单"))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.creditBalance(USER, new BigDecimal("-1"), "WALLET_RECHARGE", "R:x", "账户充值"))
                .isInstanceOf(BusinessException.class);
        verify(storage, never()).save(anyLong(), any());
    }
}
