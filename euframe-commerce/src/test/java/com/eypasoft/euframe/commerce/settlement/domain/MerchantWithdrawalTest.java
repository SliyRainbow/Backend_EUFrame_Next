package com.eypasoft.euframe.commerce.settlement.domain;

import com.eypasoft.euframe.commerce.domain.PayoutMethod;
import com.eypasoft.euframe.commerce.domain.WithdrawalStatus;
import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MerchantWithdrawalTest {

    private static final Instant NOW = Instant.parse("2026-10-20T08:00:00Z");
    private static final long MERCHANT = 11L;
    private static final long SHOPKEEPER = 31L;
    private static final long ADMIN = 1L;
    private static final long OTHER_ADMIN = 2L;
    private static final SealedPayoutAccount PAYOUT =
            new SealedPayoutAccount(PayoutMethod.ALIPAY, "sealed", "**** 0000", null);

    private static MerchantWithdrawal requested(String amount) {
        return MerchantWithdrawal.request("WD1", MERCHANT, new BigDecimal(amount), PAYOUT, SHOPKEEPER, NOW);
    }

    @Test
    void anAmountMustBePositiveWithAtMostTwoDecimals() {
        assertThat(requested("100").amount()).isEqualByComparingTo("100").hasScaleOf(2);
        assertThat(requested("100.500").amount()).isEqualTo(new BigDecimal("100.50"));
        assertThat(requested("100").status()).isEqualTo(WithdrawalStatus.REQUESTED);

        assertThatThrownBy(() -> requested("0")).isInstanceOf(BusinessException.class).hasMessageContaining("大于 0");
        assertThatThrownBy(() -> requested("-5")).isInstanceOf(BusinessException.class).hasMessageContaining("大于 0");
        assertThatThrownBy(() -> requested("100.005")).isInstanceOf(BusinessException.class)
                .hasMessageContaining("两位小数");
    }

    @Test
    void startingThePayoutClaimsItAndOnlyThatAdminMayReopenIt() {
        MerchantWithdrawal withdrawal = requested("100");

        withdrawal.startPayout(ADMIN, NOW.plusSeconds(60));
        // 同一位管理员再取一次：不改变什么
        withdrawal.startPayout(ADMIN, NOW.plusSeconds(120));

        assertThat(withdrawal.status()).isEqualTo(WithdrawalStatus.PROCESSING);
        assertThat(withdrawal.handledBy()).isEqualTo(ADMIN);
        assertThat(withdrawal.processingAt()).isEqualTo(NOW.plusSeconds(60));
        assertThat(withdrawal.closedAt()).isNull();
        assertThatThrownBy(() -> withdrawal.startPayout(OTHER_ADMIN, NOW.plusSeconds(180)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("管理员 #1");
    }

    @Test
    void onlyTheClaimingAdminRecordsThePaymentWithAReference() {
        MerchantWithdrawal withdrawal = requested("100");
        assertThatThrownBy(() -> withdrawal.markPaid(ADMIN, "2026102022001", NOW))
                .isInstanceOf(BusinessException.class).hasMessageContaining("先取收款账户");

        withdrawal.startPayout(ADMIN, NOW);
        assertThatThrownBy(() -> withdrawal.markPaid(OTHER_ADMIN, "2026102022001", NOW))
                .isInstanceOf(BusinessException.class).hasMessageContaining("只有这位管理员");
        assertThatThrownBy(() -> withdrawal.markPaid(ADMIN, "  ", NOW))
                .isInstanceOf(BusinessException.class).hasMessageContaining("流水号");

        withdrawal.markPaid(ADMIN, " 2026102022001 ", NOW.plusSeconds(300));

        assertThat(withdrawal.status()).isEqualTo(WithdrawalStatus.PAID);
        assertThat(withdrawal.paymentReference()).isEqualTo("2026102022001");
        assertThat(withdrawal.closedAt()).isEqualTo(NOW.plusSeconds(300));
        assertThatThrownBy(() -> withdrawal.markPaid(ADMIN, "again", NOW)).isInstanceOf(BusinessException.class)
                .hasMessageContaining("已经办结");
        assertThatThrownBy(() -> withdrawal.reject(ADMIN, "错了", NOW)).isInstanceOf(BusinessException.class);
    }

    @Test
    void aQueuedWithdrawalCanBeRejectedByAnyAdminButAClaimedOneOnlyByItsHandler() {
        MerchantWithdrawal queued = requested("100");
        assertThatThrownBy(() -> queued.reject(ADMIN, " ", NOW)).isInstanceOf(BusinessException.class)
                .hasMessageContaining("驳回原因");
        // 原因不合格时什么都没改
        assertThat(queued.handledBy()).isNull();

        queued.reject(OTHER_ADMIN, "账户户名与实名不符", NOW);
        assertThat(queued.status()).isEqualTo(WithdrawalStatus.REJECTED);
        assertThat(queued.handledBy()).isEqualTo(OTHER_ADMIN);
        assertThat(queued.processingAt()).isNull();

        MerchantWithdrawal claimed = requested("100");
        claimed.startPayout(ADMIN, NOW);
        assertThatThrownBy(() -> claimed.reject(OTHER_ADMIN, "不打了", NOW)).isInstanceOf(BusinessException.class)
                .hasMessageContaining("只有这位管理员");
        claimed.reject(ADMIN, "收款账户无效，转账被退回", NOW.plusSeconds(60));
        assertThat(claimed.status()).isEqualTo(WithdrawalStatus.REJECTED);
        assertThat(claimed.processingAt()).isEqualTo(NOW);
        assertThat(claimed.rejectReason()).isEqualTo("收款账户无效，转账被退回");
    }

    @Test
    void theShopkeeperCanCancelOnlyBeforeThePlatformStartsPaying() {
        MerchantWithdrawal queued = requested("100");
        queued.cancel(NOW);
        assertThat(queued.status()).isEqualTo(WithdrawalStatus.CANCELLED);
        assertThat(queued.handledBy()).isNull();
        assertThat(queued.closedAt()).isEqualTo(NOW);
        assertThatThrownBy(() -> queued.cancel(NOW)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> queued.startPayout(ADMIN, NOW)).isInstanceOf(BusinessException.class);

        MerchantWithdrawal claimed = requested("100");
        claimed.startPayout(ADMIN, NOW);
        // 平台正在转账：这时撤回、钱回到可提现、再申请一次，同一笔钱就会被打两次
        assertThatThrownBy(() -> claimed.cancel(NOW)).isInstanceOf(BusinessException.class)
                .hasMessageContaining("不能撤回");
        assertThat(claimed.status()).isEqualTo(WithdrawalStatus.PROCESSING);
    }
}
