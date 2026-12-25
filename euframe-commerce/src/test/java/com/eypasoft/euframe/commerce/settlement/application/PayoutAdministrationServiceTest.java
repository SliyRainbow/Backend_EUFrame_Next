package com.eypasoft.euframe.commerce.settlement.application;

import com.eypasoft.euframe.commerce.aftersale.application.InMemoryAfterSales;
import com.eypasoft.euframe.commerce.application.port.in.ManageMerchantPayoutsUseCase.MerchantFundsView;
import com.eypasoft.euframe.commerce.application.port.in.ManageMerchantPayoutsUseCase.WithdrawalAdminView;
import com.eypasoft.euframe.commerce.application.port.in.ManageMerchantPayoutsUseCase.WithdrawalPayout;
import com.eypasoft.euframe.commerce.domain.PaymentMethod;
import com.eypasoft.euframe.commerce.domain.PayoutMethod;
import com.eypasoft.euframe.commerce.domain.WithdrawalStatus;
import com.eypasoft.euframe.commerce.merchant.application.MerchantStorageStub;
import com.eypasoft.euframe.commerce.order.application.InMemoryOrders;
import com.eypasoft.euframe.commerce.settlement.application.port.out.WithdrawalNotificationPort;
import com.eypasoft.euframe.commerce.settlement.domain.MerchantSettlement;
import com.eypasoft.euframe.commerce.settlement.domain.PayoutAccount;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PayoutAdministrationServiceTest {

    private static final long MERCHANT = 11L;
    private static final long SHOPKEEPER = 31L;
    private static final long ADMIN = 1L;
    private static final long OTHER_ADMIN = 2L;
    private static final Instant NOW = Instant.parse("2026-10-20T08:00:00Z");
    private static final PayoutAccount CARD = new PayoutAccount(PayoutMethod.BANK_CARD, "张三丰",
            "6222 0202 0000 6789", "招商银行杭州分行");

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final InMemoryOrders orders = new InMemoryOrders(clock);
    private final InMemoryAfterSales afterSales = new InMemoryAfterSales(orders);
    private final InMemorySettlements settlements = new InMemorySettlements(orders, afterSales);
    private final InMemoryPayouts payouts = new InMemoryPayouts();
    private final MerchantStorageStub merchants = new MerchantStorageStub(MERCHANT, SHOPKEEPER);
    private final PayoutAccountSealer sealer = new PayoutAccountSealer(new FakeSecretCipher());
    private final RuntimeSettingsProvider runtimeSettings = mock(RuntimeSettingsProvider.class);
    private final RecordingWithdrawalNotifications notifications = new RecordingWithdrawalNotifications();
    private MerchantPayoutService shopkeeper;
    private PayoutAdministrationService platform;

    @BeforeEach
    void setUp() {
        when(runtimeSettings.minWithdrawAmount()).thenReturn(new BigDecimal("100"));
        shopkeeper = new MerchantPayoutService(payouts, settlements, merchants, merchants.workspace(), sealer,
                runtimeSettings, mock(AccountPasswordVerifier.class), TransactionOperations.withoutTransaction(), clock);
        MerchantSettlementService settlementService = new MerchantSettlementService(settlements, payouts, orders,
                afterSales, merchants, merchants.workspace(), mock(WalletPayment.class),
                TransactionOperations.withoutTransaction(), clock);
        platform = new PayoutAdministrationService(payouts, settlementService, merchants.directory(), sealer,
                notifications, clock);
        settlements.save(MerchantSettlement.ofMoney(901L, MERCHANT, PaymentMethod.CASH, new BigDecimal("500.00"),
                BigDecimal.ZERO, new BigDecimal("0.0500"), NOW));
        shopkeeper.saveAccount(SHOPKEEPER, CARD, "FixturePassword1234");
    }

    private long requested(String amount) {
        return shopkeeper.requestWithdrawal(SHOPKEEPER, new BigDecimal(amount)).id();
    }

    @Test
    void theQueueListsWithdrawalsOldestFirstWithTheShopAndOnlyAMaskedAccount() {
        long first = requested("200");

        WithdrawalAdminView view = platform.withdrawals(WithdrawalStatus.REQUESTED, new PageWindow(0, 20)).content()
                .getFirst();

        assertThat(view.id()).isEqualTo(first);
        assertThat(view.merchantName()).isEqualTo(MerchantStorageStub.DISPLAY_NAME);
        assertThat(view.accountMask()).isEqualTo("**** 6789");
        assertThat(view.bankName()).isEqualTo("招商银行杭州分行");
        assertThat(view.handledBy()).isNull();
        assertThat(platform.withdrawals(WithdrawalStatus.PROCESSING, new PageWindow(0, 20)).content()).isEmpty();
    }

    @Test
    void startingAPayoutRevealsTheAccountAndClaimsTheWithdrawal() {
        // 认领本身不通知：钱还没动
        long withdrawal = requested("200");

        WithdrawalPayout payout = platform.startPayout(withdrawal, ADMIN);

        assertThat(payout.holderName()).isEqualTo("张三丰");
        assertThat(payout.accountNo()).isEqualTo("6222020200006789");
        assertThat(payout.withdrawal().status()).isEqualTo(WithdrawalStatus.PROCESSING);
        assertThat(payout.withdrawal().handledBy()).isEqualTo(ADMIN);
        assertThat(payout.withdrawal().processingAt()).isEqualTo(NOW);
        // 改状态先锁那一笔
        assertThat(payouts.lockedWithdrawals()).containsExactly(withdrawal);
        // 同一位管理员可以再取；另一位不行——两个人各转一次，就打了两次
        assertThat(platform.startPayout(withdrawal, ADMIN).accountNo()).isEqualTo("6222020200006789");
        assertThatThrownBy(() -> platform.startPayout(withdrawal, OTHER_ADMIN)).isInstanceOf(BusinessException.class)
                .hasMessageContaining("管理员 #1");
        assertThat(notifications.published()).isEmpty();
    }

    @Test
    void theClaimingAdminRecordsThePaymentAndTheMoneyStaysWithdrawn() {
        long withdrawal = requested("200");
        platform.startPayout(withdrawal, ADMIN);

        assertThatThrownBy(() -> platform.markPaid(withdrawal, OTHER_ADMIN, "2026102022001"))
                .isInstanceOf(BusinessException.class);
        WithdrawalAdminView paid = platform.markPaid(withdrawal, ADMIN, "2026102022001");

        assertThat(paid.status()).isEqualTo(WithdrawalStatus.PAID);
        assertThat(paid.paymentReference()).isEqualTo("2026102022001");
        assertThat(paid.closedAt()).isEqualTo(NOW);
        MerchantFundsView funds = platform.fundsOf(MERCHANT);
        assertThat(funds.withdrawnAmount()).isEqualByComparingTo("200");
        assertThat(funds.withdrawingAmount()).isEqualByComparingTo("0");
        // 500 抽 5% 得 475，打出去 200，还能提 275
        assertThat(funds.settledNetAmount()).isEqualByComparingTo("475");
        assertThat(funds.availableAmount()).isEqualByComparingTo("275");
        // 店主收到通知：钱打出去了，凭流水号核账
        assertThat(notifications.published()).singleElement().satisfies(notice -> {
            assertThat(notice.recipientId()).isEqualTo(SHOPKEEPER);
            assertThat(notice.event()).isEqualTo(WithdrawalNotificationPort.Event.MERCHANT_WITHDRAWAL_PAID);
            assertThat(notice.amount()).isEqualByComparingTo("200");
            assertThat(notice.detail()).isEqualTo("2026102022001");
        });
    }

    @Test
    void aRejectionGivesTheMoneyBackAndTellsTheShopkeeperWhy() {
        long withdrawal = requested("475");
        assertThat(platform.fundsOf(MERCHANT).availableAmount()).isEqualByComparingTo("0");

        WithdrawalAdminView rejected = platform.reject(withdrawal, OTHER_ADMIN, "开户行与卡号不符，请核对后重新申请");

        assertThat(rejected.status()).isEqualTo(WithdrawalStatus.REJECTED);
        assertThat(rejected.handledBy()).isEqualTo(OTHER_ADMIN);
        assertThat(shopkeeper.withdrawals(SHOPKEEPER, new PageWindow(0, 20)).content().getFirst().rejectReason())
                .isEqualTo("开户行与卡号不符，请核对后重新申请");
        assertThat(platform.fundsOf(MERCHANT).availableAmount()).isEqualByComparingTo("475");
        assertThat(notifications.published()).singleElement().satisfies(notice -> {
            assertThat(notice.event()).isEqualTo(WithdrawalNotificationPort.Event.MERCHANT_WITHDRAWAL_REJECTED);
            assertThat(notice.detail()).isEqualTo("开户行与卡号不符，请核对后重新申请");
        });
    }

    @Test
    void anUnknownWithdrawalIsNotFound() {
        assertThatThrownBy(() -> platform.startPayout(404L, ADMIN)).isInstanceOf(BusinessException.class)
                .hasMessageContaining("不存在");
        assertThatThrownBy(() -> platform.markPaid(404L, ADMIN, "x")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> platform.reject(404L, ADMIN, "x")).isInstanceOf(BusinessException.class);
    }
}
