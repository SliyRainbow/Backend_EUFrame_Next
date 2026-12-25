package com.eypasoft.euframe.commerce.payment.application;

import com.eypasoft.euframe.testsupport.PaymentTestKeys;

import com.eypasoft.euframe.commerce.payment.application.port.out.EpayClient;
import com.eypasoft.euframe.commerce.payment.application.port.out.WalletRechargePersistencePort;
import com.eypasoft.euframe.commerce.payment.domain.WalletRecharge;
import com.eypasoft.euframe.commerce.payment.domain.WalletRechargeStatus;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.user.api.WalletPayment;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ImportedRechargeTest {
    @Test
    void refundedRechargeCannotBeCreditedAgainBySyncOrNotify() {
        var storage = mock(WalletRechargePersistencePort.class);
        var gateway = mock(EpayClient.class);
        var wallet = mock(WalletPayment.class);
        var settings = mock(RuntimeSettingsProvider.class);
        var recharge = WalletRecharge.rehydrate(8, "recorded", 91, new BigDecimal("12.34"),
                WalletRechargeStatus.REFUNDED, "transaction", null, 0, Instant.EPOCH, "EPAY_WECHAT");
        when(storage.findByPayNo("recorded")).thenReturn(Optional.of(recharge));
        when(storage.findByPayNoForUpdate("recorded")).thenReturn(Optional.of(recharge));
        var service = new WalletRechargeService(storage, gateway, wallet, settings,
                TransactionOperations.withoutTransaction(), Clock.systemUTC());
        assertThat(service.syncRecharge(91, "recorded").status()).isEqualTo(WalletRechargeStatus.REFUNDED);
        assertThat(service.handleVerifiedNotify(Map.of("out_trade_no", "recorded"))).isEqualTo("fail");
        assertThatThrownBy(() -> recharge.markPaid("another", Map.of(), Instant.now())).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(gateway, wallet, settings);
    }

    @Test
    void aRechargeRefundedDuringGatewayQueryIsNotCreditedAgain() {
        var storage = mock(WalletRechargePersistencePort.class);
        var gateway = mock(EpayClient.class);
        var wallet = mock(WalletPayment.class);
        var settings = mock(RuntimeSettingsProvider.class);
        var epay = new RuntimeSettingsProvider.EpaySettings(true, "https://pay.example.com", "1001",
                PaymentTestKeys.MERCHANT_PRIVATE, PaymentTestKeys.PLATFORM_PUBLIC, true, true);
        var pending = WalletRecharge.rehydrate(8, "recorded", 91, new BigDecimal("12.34"),
                WalletRechargeStatus.CREATED, null, null, 0, null, "EPAY");
        var refunded = WalletRecharge.rehydrate(8, "recorded", 91, new BigDecimal("12.34"),
                WalletRechargeStatus.REFUNDED, "transaction", null, 1, Instant.EPOCH, "EPAY");
        when(settings.epay()).thenReturn(epay);
        when(storage.findByPayNo("recorded")).thenReturn(Optional.of(pending), Optional.of(refunded));
        when(storage.findByPayNoForUpdate("recorded")).thenReturn(Optional.of(refunded));
        when(gateway.queryOrder(epay, "recorded"))
                .thenReturn(new EpayClient.EpayOrderQueryResult(true, "transaction", Map.of("money", "12.34")));
        var service = new WalletRechargeService(storage, gateway, wallet, settings,
                TransactionOperations.withoutTransaction(), Clock.systemUTC());

        assertThat(service.syncRecharge(91, "recorded").status()).isEqualTo(WalletRechargeStatus.REFUNDED);
        verifyNoInteractions(wallet);
    }
}
