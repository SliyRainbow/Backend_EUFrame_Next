package com.eypasoft.euframe.commerce.settlement.application;

import com.eypasoft.euframe.commerce.aftersale.application.InMemoryAfterSales;
import com.eypasoft.euframe.commerce.domain.PaymentMethod;
import com.eypasoft.euframe.commerce.domain.PayoutMethod;
import com.eypasoft.euframe.commerce.domain.WithdrawalStatus;
import com.eypasoft.euframe.commerce.merchant.application.MerchantStorageStub;
import com.eypasoft.euframe.commerce.order.application.InMemoryOrders;
import com.eypasoft.euframe.commerce.settlement.application.MerchantPayoutService.PayoutAccountView;
import com.eypasoft.euframe.commerce.settlement.application.MerchantPayoutService.WithdrawalView;
import com.eypasoft.euframe.commerce.settlement.domain.MerchantSettlement;
import com.eypasoft.euframe.commerce.settlement.domain.PayoutAccount;
import com.eypasoft.euframe.commerce.settlement.domain.SealedPayoutAccount;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.user.api.AccountPasswordVerifier;
import com.eypasoft.euframe.user.api.WalletPayment;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MerchantPayoutServiceTest {

    private static final long MERCHANT = 11L;
    private static final long SHOPKEEPER = 31L;
    private static final long OTHER_MERCHANT = 12L;
    private static final long OTHER_SHOPKEEPER = 32L;
    private static final long STRANGER = 99L;
    private static final long ADMIN = 1L;
    private static final Instant NOW = Instant.parse("2026-10-20T08:00:00Z");
    private static final PayoutAccount ALIPAY =
            new PayoutAccount(PayoutMethod.ALIPAY, "张三丰", "13800006789", null);
    private static final String VALID_PASSWORD = "ShopkeeperPassword123!";

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final InMemoryOrders orders = new InMemoryOrders(clock);
    private final InMemorySettlements settlements = new InMemorySettlements(orders, new InMemoryAfterSales(orders));
    private final InMemoryPayouts payouts = new InMemoryPayouts();
    private final MerchantStorageStub merchants = spy(new MerchantStorageStub(MERCHANT, SHOPKEEPER)
            .withShop(OTHER_MERCHANT, OTHER_SHOPKEEPER));
    private final FakeSecretCipher cipher = new FakeSecretCipher();
    private final PayoutAccountSealer sealer = new PayoutAccountSealer(cipher);
    private final RuntimeSettingsProvider runtimeSettings = mock(RuntimeSettingsProvider.class);
    private final AccountPasswordVerifier passwordVerifier = (userId, rawPassword) -> {
        if (!VALID_PASSWORD.equals(rawPassword)) {
            throw new BusinessException(403, "auth.invalid_current_password", "当前登录密码不正确");
        }
    };
    private final AtomicLong orderSequence = new AtomicLong(500);
    private MerchantPayoutService service;

    @BeforeEach
    void setUp() {
        when(runtimeSettings.minWithdrawAmount()).thenReturn(new BigDecimal("100"));
        service = new MerchantPayoutService(payouts, settlements, merchants, merchants.workspace(), sealer,
                runtimeSettings, passwordVerifier, TransactionOperations.withoutTransaction(), clock);
    }

    /** 记一笔不抽成的结算，店铺所得就是 {@code net}。 */
    private void settled(long merchantId, String net) {
        settlements.save(MerchantSettlement.ofMoney(orderSequence.incrementAndGet(), merchantId, PaymentMethod.CASH,
                new BigDecimal(net), BigDecimal.ZERO, BigDecimal.ZERO, NOW));
    }

    private PayoutAdministrationService administration() {
        MerchantSettlementService settlementService = new MerchantSettlementService(settlements, payouts, orders,
                new InMemoryAfterSales(orders), merchants, merchants.workspace(), mock(WalletPayment.class),
                TransactionOperations.withoutTransaction(), clock);
        return new PayoutAdministrationService(payouts, settlementService, merchants.directory(), sealer,
                new RecordingWithdrawalNotifications(), clock);
    }

    @Test
    void theShopkeeperSeesTheAccountOnlyMaskedAndItIsSealedToTheShop() {
        assertThat(service.account(SHOPKEEPER)).isEmpty();

        PayoutAccountView saved = service.saveAccount(SHOPKEEPER, ALIPAY, VALID_PASSWORD);

        assertThat(saved).isEqualTo(new PayoutAccountView(PayoutMethod.ALIPAY, "张**", "**** 6789", null));
        assertThat(service.account(SHOPKEEPER)).contains(saved);
        SealedPayoutAccount sealed = payouts.findAccount(MERCHANT).orElseThrow();
        assertThat(sealed.accountCipher()).doesNotContain("13800006789");
        assertThat(sealer.open(MERCHANT, sealed)).isEqualTo(ALIPAY);
        assertThatThrownBy(() -> sealer.open(OTHER_MERCHANT, sealed)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> service.saveAccount(
                SHOPKEEPER,
                new PayoutAccount(PayoutMethod.ALIPAY, "盗号者", "attacker@example.test", null),
                "WrongPassword123"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("密码不正确");
        assertThat(sealer.open(MERCHANT, payouts.findAccount(MERCHANT).orElseThrow())).isEqualTo(ALIPAY);
        assertThatThrownBy(() -> service.account(STRANGER)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.saveAccount(STRANGER, ALIPAY, VALID_PASSWORD)).isInstanceOf(BusinessException.class);
    }

    @Test
    void aWithdrawalTakesItsShareOfTheSettledMoneyAndSnapshotsTheAccount() {
        settled(MERCHANT, "300.00");
        service.saveAccount(SHOPKEEPER, ALIPAY, VALID_PASSWORD);

        WithdrawalView requested = service.requestWithdrawal(SHOPKEEPER, new BigDecimal("120.5"));

        assertThat(requested.status()).isEqualTo(WithdrawalStatus.REQUESTED);
        assertThat(requested.amount()).isEqualTo(new BigDecimal("120.50"));
        assertThat(requested.withdrawalNo()).startsWith("WD20261020080000");
        assertThat(requested.accountMask()).isEqualTo("**** 6789");
        // 先锁店铺行：同一家店的两次申请排队
        verify(merchants).findByIdForUpdate(MERCHANT);

        // 事后改账户不影响在途的这一笔：平台打款看的是申请那一刻的账户
        service.saveAccount(SHOPKEEPER, new PayoutAccount(PayoutMethod.BANK_CARD, "张三丰", "6222020200001234",
                "招商银行"), VALID_PASSWORD);
        assertThat(service.withdrawals(SHOPKEEPER, new PageWindow(0, 20)).content()).singleElement()
                .satisfies(view -> assertThat(view.accountMask()).isEqualTo("**** 6789"));
    }

    @Test
    void aWithdrawalNeedsAnAccountAndMustBeWithinTheMinimumAndWhatIsAvailable() {
        settled(MERCHANT, "150.00");
        assertThatThrownBy(() -> service.requestWithdrawal(SHOPKEEPER, new BigDecimal("100")))
                .isInstanceOf(BusinessException.class).hasMessageContaining("收款账户");
        service.saveAccount(SHOPKEEPER, ALIPAY, VALID_PASSWORD);

        assertThatThrownBy(() -> service.requestWithdrawal(SHOPKEEPER, new BigDecimal("99.99")))
                .isInstanceOf(BusinessException.class).hasMessageContaining("不能少于 100 元");
        assertThatThrownBy(() -> service.requestWithdrawal(SHOPKEEPER, new BigDecimal("150.01")))
                .isInstanceOf(BusinessException.class).hasMessageContaining("当前可提现 150.00 元");
        // 别家店结算的钱不算进来
        settled(OTHER_MERCHANT, "1000.00");
        assertThatThrownBy(() -> service.requestWithdrawal(SHOPKEEPER, new BigDecimal("151")))
                .isInstanceOf(BusinessException.class).hasMessageContaining("可提现金额不足");

        assertThat(service.requestWithdrawal(SHOPKEEPER, new BigDecimal("150")).amount()).isEqualByComparingTo("150");
        // 下限申请之前就能看到
        assertThat(service.policy(SHOPKEEPER).minAmount()).isEqualByComparingTo("100");
        assertThatThrownBy(() -> service.policy(STRANGER)).isInstanceOf(BusinessException.class);
        assertThat(payouts.withdrawalTotalsOf(MERCHANT).withdrawing()).isEqualByComparingTo("150");
    }

    @Test
    void onlyOneWithdrawalWaitsAtATimeAndWhatIsWithdrawnStaysTaken() {
        settled(MERCHANT, "500.00");
        service.saveAccount(SHOPKEEPER, ALIPAY, VALID_PASSWORD);
        WithdrawalView first = service.requestWithdrawal(SHOPKEEPER, new BigDecimal("200"));

        assertThatThrownBy(() -> service.requestWithdrawal(SHOPKEEPER, new BigDecimal("100")))
                .isInstanceOf(BusinessException.class).hasMessageContaining("已有一笔提现");

        PayoutAdministrationService platform = administration();
        platform.startPayout(first.id(), ADMIN);
        assertThatThrownBy(() -> service.requestWithdrawal(SHOPKEEPER, new BigDecimal("100")))
                .isInstanceOf(BusinessException.class).hasMessageContaining("已有一笔提现");
        platform.markPaid(first.id(), ADMIN, "2026102022001");

        // 打出去的 200 仍然占着：只剩 300 可提
        assertThatThrownBy(() -> service.requestWithdrawal(SHOPKEEPER, new BigDecimal("300.01")))
                .isInstanceOf(BusinessException.class).hasMessageContaining("当前可提现 300.00 元");
        assertThat(service.requestWithdrawal(SHOPKEEPER, new BigDecimal("300")).status())
                .isEqualTo(WithdrawalStatus.REQUESTED);
    }

    @Test
    void aCancelledOrRejectedWithdrawalGivesTheMoneyBack() {
        settled(MERCHANT, "300.00");
        service.saveAccount(SHOPKEEPER, ALIPAY, VALID_PASSWORD);
        WithdrawalView cancelled = service.cancelWithdrawal(SHOPKEEPER,
                service.requestWithdrawal(SHOPKEEPER, new BigDecimal("300")).id());
        assertThat(cancelled.status()).isEqualTo(WithdrawalStatus.CANCELLED);
        assertThat(cancelled.closedAt()).isEqualTo(NOW);
        // 撤回锁着那一笔判断，与平台认领排队
        assertThat(payouts.lockedWithdrawals()).containsExactly(cancelled.id());

        long rejected = service.requestWithdrawal(SHOPKEEPER, new BigDecimal("300")).id();
        administration().reject(rejected, ADMIN, "户名与店铺实名不符");

        assertThat(service.requestWithdrawal(SHOPKEEPER, new BigDecimal("300")).amount()).isEqualByComparingTo("300");
    }

    @Test
    void aShopkeeperCannotCancelAnotherShopsWithdrawalOrOneThePlatformIsPaying() {
        settled(OTHER_MERCHANT, "300.00");
        service.saveAccount(OTHER_SHOPKEEPER, ALIPAY, VALID_PASSWORD);
        long othersWithdrawal = service.requestWithdrawal(OTHER_SHOPKEEPER, new BigDecimal("300")).id();

        assertThatThrownBy(() -> service.cancelWithdrawal(SHOPKEEPER, othersWithdrawal))
                .isInstanceOf(BusinessException.class).hasMessageContaining("不存在");

        administration().startPayout(othersWithdrawal, ADMIN);
        assertThatThrownBy(() -> service.cancelWithdrawal(OTHER_SHOPKEEPER, othersWithdrawal))
                .isInstanceOf(BusinessException.class).hasMessageContaining("不能撤回");
        assertThat(payouts.findWithdrawal(othersWithdrawal).orElseThrow().status())
                .isEqualTo(WithdrawalStatus.PROCESSING);
    }
}
