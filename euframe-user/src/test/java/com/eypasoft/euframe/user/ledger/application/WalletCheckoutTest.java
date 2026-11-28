package com.eypasoft.euframe.user.ledger.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.user.api.WalletPayment;
import com.eypasoft.euframe.user.ledger.domain.WalletCharge;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

/** 系统商城结账的共用几步：请求标识的校验、单号的形状、按资产扣到钱包的哪一边。 */
class WalletCheckoutTest {

    private final WalletPayment wallet = mock(WalletPayment.class);
    private final WalletCheckout checkout = new WalletCheckout(wallet);

    @Test
    void anIdempotencyKeyIsTrimmedAndBounded() {
        assertThat(WalletCheckout.requireIdempotencyKey("  click-1 ")).isEqualTo("click-1");
        for (String key : new String[]{null, " ", "k".repeat(WalletCheckout.IDEMPOTENCY_KEY_MAX_LENGTH + 1)}) {
            assertThatThrownBy(() -> WalletCheckout.requireIdempotencyKey(key))
                    .isInstanceOfSatisfying(BusinessException.class, e -> {
                        assertThat(e.getStatus()).isEqualTo(400);
                        assertThat(e.getMessageKey()).isEqualTo("wallet.purchase_key_invalid");
                    });
        }
    }

    @Test
    void aPurchaseNumberCarriesItsPrefixAndTheSecondInUtc() {
        String purchaseNo = WalletCheckout.newPurchaseNo('P', Instant.parse("2026-10-05T08:00:01Z"));

        assertThat(purchaseNo).startsWith("P20261005080001").hasSize(23);
        assertThat(WalletCheckout.newPurchaseNo('P', Instant.EPOCH)).isNotEqualTo(WalletCheckout.newPurchaseNo('P', Instant.EPOCH));
    }

    @Test
    void eachChargeGoesToItsOwnSideOfTheWallet() {
        checkout.pay(7L, WalletCharge.ofPoints(500), "TYPE", "P1", "买积分");
        checkout.pay(7L, WalletCharge.ofBalance(new BigDecimal("6.00")), "TYPE", "P2", "买余额");

        verify(wallet).debitPoints(7L, 500L, "TYPE", "P1", "买积分");
        verify(wallet).debitBalance(7L, new BigDecimal("6.00"), "TYPE", "P2", "买余额");
        verifyNoMoreInteractions(wallet);
    }
}
