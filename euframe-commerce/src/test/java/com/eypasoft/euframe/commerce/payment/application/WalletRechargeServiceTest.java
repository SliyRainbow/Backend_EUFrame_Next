package com.eypasoft.euframe.commerce.payment.application;

import com.eypasoft.euframe.testsupport.PaymentTestKeys;

import com.eypasoft.euframe.common.model.OnlinePaymentChannel;

import com.eypasoft.euframe.commerce.payment.application.port.out.EpayClient;
import com.eypasoft.euframe.commerce.payment.domain.EpaySigner;
import com.eypasoft.euframe.commerce.payment.domain.WalletRechargeStatus;
import com.eypasoft.euframe.commerce.payment.domain.WalletRecharge;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider.EpaySettings;
import com.eypasoft.euframe.user.api.WalletPayment;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.anyLong;

class WalletRechargeServiceTest {

    private static final long USER = 21L;
    private static final Instant NOW = Instant.parse("2026-09-20T08:00:00Z");
    private static final String KEY = "test-merchant-key";
    private static final EpaySettings CONFIGURED =
            new EpaySettings(true, "https://pay.example.com", "1001", PaymentTestKeys.MERCHANT_PRIVATE, PaymentTestKeys.PLATFORM_PUBLIC, true, true);

    private InMemoryWalletRecharges recharges;
    private FakeEpayClient epayClient;
    private WalletPayment wallet;
    private RuntimeSettingsProvider settings;
    private WalletRechargeService service;

    @BeforeEach
    void setUp() {
        recharges = new InMemoryWalletRecharges();
        epayClient = new FakeEpayClient();
        wallet = mock(WalletPayment.class);
        settings = mock(RuntimeSettingsProvider.class);
        when(settings.epay()).thenReturn(CONFIGURED);
        when(settings.siteUrl()).thenReturn("https://example.com");
        service = new WalletRechargeService(recharges, epayClient, wallet, settings,
                TransactionOperations.withoutTransaction(), Clock.fixed(NOW, ZoneOffset.UTC));
    }

    /** 造一份签名合法的充值成功通知。 */
    private Map<String, String> signedNotify(String payNo, String money) {
        return signedNotify(payNo, money, "2026092122001400001");
    }

    private Map<String, String> signedNotify(String payNo, String money, String tradeNo) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("pid", "1001");
        params.put("out_trade_no", payNo);
        params.put("trade_no", tradeNo);
        params.put("trade_status", "TRADE_SUCCESS");
        params.put("money", money);
        params.put("timestamp", Long.toString(java.time.Instant.now().getEpochSecond()));
        params.put("sign_type", "RSA");
        params.put("sign", EpaySigner.sign(params, PaymentTestKeys.PLATFORM_PRIVATE));
        params.put("sign_type", "RSA");
        return params;
    }

    // ------------------------------------------------------------------
    // 发起
    // ------------------------------------------------------------------

    @Test
    void rejectsExtremeDecimalScalesWithoutCreatingARecharge() {
        assertThatThrownBy(() -> service.initiate(21L, new BigDecimal("1e-2147483647"), OnlinePaymentChannel.ALIPAY))
                .isInstanceOf(com.eypasoft.euframe.common.exception.BusinessException.class);
    }

    @Test
    void initiatingCreatesAnRPrefixedRechargeAndASignedPostForm() {
        WalletRechargeService.RechargeInitiation initiation =
                service.initiate(USER, new BigDecimal("50.00"), OnlinePaymentChannel.ALIPAY);

        // R 前缀：与订单支付的 payNo 在同一命名空间里一眼可辨
        assertThat(initiation.payNo()).startsWith("R");
        assertThat(initiation.payment().action()).isEqualTo("https://pay.example.com/api/pay/submit");
        assertThat(initiation.payment().method()).isEqualTo("POST");
        assertThat(initiation.payment().fields()).containsEntry("out_trade_no", initiation.payNo())
                .containsEntry("money", "50.00").containsEntry("sign_type", "RSA").containsEntry("type", "alipay");
        assertThat(EpaySigner.verifyMessage(initiation.payment().fields(), PaymentTestKeys.MERCHANT_PUBLIC)).isTrue();
        assertThat(initiation.payment().fields()).doesNotContainValue(PaymentTestKeys.MERCHANT_PRIVATE);
        String returnUrl = initiation.payment().fields().get("return_url");
        assertThat(returnUrl).isEqualTo("https://example.com/account/wallet?payNo=" + initiation.payNo());
        assertThat(returnUrl).doesNotContain("&");
        assertThat(recharges.findByPayNo(initiation.payNo())).hasValueSatisfying(recharge -> {
            assertThat(recharge.userId()).isEqualTo(USER);
            assertThat(recharge.amount()).isEqualByComparingTo("50.00");
            assertThat(recharge.status()).isEqualTo(WalletRechargeStatus.CREATED);
        });
    }

    @Test
    void invalidAmountsAreRejected() {
        // 0、负数、超过两位小数：都不是能充的金额
        assertThatThrownBy(() -> service.initiate(USER, BigDecimal.ZERO, OnlinePaymentChannel.ALIPAY))
                .isInstanceOf(BusinessException.class).hasMessageContaining("金额");
        assertThatThrownBy(() -> service.initiate(USER, new BigDecimal("-1"), OnlinePaymentChannel.ALIPAY))
                .isInstanceOf(BusinessException.class).hasMessageContaining("金额");
        assertThatThrownBy(() -> service.initiate(USER, new BigDecimal("0.001"), OnlinePaymentChannel.ALIPAY))
                .isInstanceOf(BusinessException.class).hasMessageContaining("金额");
    }

    @Test
    void aSingleRechargeIsCappedAt50000() {
        // 余额是站内能直接花的钱：一次充得越多，盗号、误操作时的损失就越大
        assertThat(service.initiate(USER, new BigDecimal("50000"), OnlinePaymentChannel.ALIPAY).amount()).isEqualByComparingTo("50000.00");
        assertThatThrownBy(() -> service.initiate(USER, new BigDecimal("50000.01"), OnlinePaymentChannel.ALIPAY))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("单笔充值不能超过 50000.00 元");
        assertThat(recharges.findByPayNo("never")).isEmpty();
    }

    @Test
    void theRechargeAmountIsStoredWithTwoDecimals() {
        WalletRechargeService.RechargeInitiation initiation = service.initiate(USER, new BigDecimal("10"), OnlinePaymentChannel.ALIPAY);

        assertThat(initiation.amount().scale()).isEqualTo(2);
        assertThat(initiation.payment().fields()).containsEntry("money", "10.00");
    }

    @Test
    void initiatingWithoutConfigurationIsA503() {
        when(settings.epay()).thenReturn(new EpaySettings(false, "", "", PaymentTestKeys.MERCHANT_PRIVATE, PaymentTestKeys.PLATFORM_PUBLIC, true, true));

        assertThatThrownBy(() -> service.initiate(USER, new BigDecimal("50.00"), OnlinePaymentChannel.ALIPAY))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("暂未配置");
    }

    // ------------------------------------------------------------------
    // 通知入账（调用方已验签）
    // ------------------------------------------------------------------

    @Test
    void aVerifiedNotifyCreditsTheWallet() {
        WalletRechargeService.RechargeInitiation initiation =
                service.initiate(USER, new BigDecimal("50.00"), OnlinePaymentChannel.ALIPAY);

        String answer = service.handleVerifiedNotify(signedNotify(initiation.payNo(), "50.00"));

        assertThat(answer).isEqualTo("success");
        // 幂等键是充值单号：重复通知/补单不重复入账
        verify(wallet).creditBalance(eq(USER), eq(new BigDecimal("50.00")), eq("WALLET_RECHARGE"),
                eq(initiation.payNo()), anyString());
        assertThat(recharges.findByPayNo(initiation.payNo()).orElseThrow().isPaid()).isTrue();
    }

    @Test
    void aDuplicateNotifyDoesNotCreditTwice() {
        WalletRechargeService.RechargeInitiation initiation =
                service.initiate(USER, new BigDecimal("50.00"), OnlinePaymentChannel.ALIPAY);
        service.handleVerifiedNotify(signedNotify(initiation.payNo(), "50.00"));

        String answer = service.handleVerifiedNotify(signedNotify(initiation.payNo(), "50.00"));

        assertThat(answer).isEqualTo("success");
        verify(wallet, org.mockito.Mockito.times(1)).creditBalance(anyLong(), any(), anyString(),
                anyString(), anyString());
    }

    @Test
    void aSecondTradeOnAPaidRechargeIsAcknowledgedButNotCreditedAgain() {
        WalletRechargeService.RechargeInitiation initiation =
                service.initiate(USER, new BigDecimal("50.00"), OnlinePaymentChannel.ALIPAY);
        service.handleVerifiedNotify(signedNotify(initiation.payNo(), "50.00"));

        // 个别易支付实现允许同一单号重复下单：同一张充值单又成交了一笔。告警由人工退回，不再入账一次
        String answer = service.handleVerifiedNotify(signedNotify(initiation.payNo(), "50.00", "T-SECOND"));
        assertThat(service.handleVerifiedNotify(signedNotify(initiation.payNo(), "50.00", "T-SECOND"))).isEqualTo("success");
        long rechargeId = recharges.findByPayNo(initiation.payNo()).orElseThrow().id();
        assertThat(recharges.recordAdditionalReceipt(rechargeId, "T-SECOND")).isFalse();

        assertThat(answer).isEqualTo("success");
        verify(wallet, org.mockito.Mockito.times(1)).creditBalance(anyLong(), any(), anyString(),
                anyString(), anyString());
        assertThat(recharges.findByPayNo(initiation.payNo()).orElseThrow().channelTradeNo())
                .isEqualTo("2026092122001400001");
    }

    @Test
    void aMismatchedAmountIsRecordedButNotCredited() {
        WalletRechargeService.RechargeInitiation initiation =
                service.initiate(USER, new BigDecimal("50.00"), OnlinePaymentChannel.ALIPAY);

        String answer = service.handleVerifiedNotify(signedNotify(initiation.payNo(), "0.01"));

        assertThat(answer).isEqualTo("fail");
        verify(wallet, never()).creditBalance(anyLong(), any(), anyString(), anyString(), anyString());
        assertThat(recharges.findByPayNo(initiation.payNo()).orElseThrow().notifyCount()).isEqualTo(1);
    }

    // ------------------------------------------------------------------
    // 主动补单
    // ------------------------------------------------------------------

    @Test
    void syncCreditsWhenTheChannelSaysPaid() {
        WalletRechargeService.RechargeInitiation initiation =
                service.initiate(USER, new BigDecimal("50.00"), OnlinePaymentChannel.ALIPAY);
        epayClient.everythingPaid("50.00");

        WalletRecharge synced = service.syncRecharge(USER, initiation.payNo());

        assertThat(synced.isPaid()).isTrue();
        verify(wallet).creditBalance(eq(USER), eq(new BigDecimal("50.00")), eq("WALLET_RECHARGE"),
                eq(initiation.payNo()), anyString());
    }

    @Test
    void syncLeavesTheRechargeAloneWhenUnpaid() {
        WalletRechargeService.RechargeInitiation initiation =
                service.initiate(USER, new BigDecimal("50.00"), OnlinePaymentChannel.ALIPAY);

        WalletRecharge synced = service.syncRecharge(USER, initiation.payNo());

        assertThat(synced.isPaid()).isFalse();
        verify(wallet, never()).creditBalance(anyLong(), any(), anyString(), anyString(), anyString());
    }

    @Test
    void syncingSomeoneElsesRechargeIsA404() {
        WalletRechargeService.RechargeInitiation initiation =
                service.initiate(USER, new BigDecimal("50.00"), OnlinePaymentChannel.ALIPAY);

        // 充值单归谁不该被枚举出来：他人的单号是 404，不是 403
        assertThatThrownBy(() -> service.syncRecharge(99L, initiation.payNo()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("充值单不存在");
    }

    @Test
    void syncPreservesNullFieldsAndCreditsOnlyOnce() {
        var initiation = service.initiate(USER, new BigDecimal("0.10"), OnlinePaymentChannel.ALIPAY);
        var raw = new LinkedHashMap<String, Object>();
        raw.put("money", "0.10");
        raw.put("param", null);
        raw.put("payurl", null);
        epayClient.answerEverything(new EpayClient.EpayOrderQueryResult(true, "T1", raw));

        service.syncRecharge(USER, initiation.payNo());
        service.syncRecharge(USER, initiation.payNo());

        assertThat(recharges.findByPayNo(initiation.payNo()).orElseThrow().rawNotify())
                .containsEntry("param", null).containsEntry("payurl", null);
        verify(wallet, org.mockito.Mockito.times(1)).creditBalance(eq(USER), eq(new BigDecimal("0.10")),
                eq("WALLET_RECHARGE"), eq(initiation.payNo()), anyString());
    }

    @Test
    void syncRejectsAnIncorrectAmountWithoutCrediting() {
        var initiation = service.initiate(USER, new BigDecimal("50.00"), OnlinePaymentChannel.ALIPAY);
        epayClient.answerEverything(new EpayClient.EpayOrderQueryResult(true, "T1", Map.of("money", "0.01")));

        assertThatThrownBy(() -> service.syncRecharge(USER, initiation.payNo()))
                .isInstanceOf(BusinessException.class);
        assertThat(recharges.findByPayNo(initiation.payNo()).orElseThrow().isPaid()).isFalse();
        verify(wallet, never()).creditBalance(anyLong(), any(), anyString(), anyString(), anyString());
    }
}
