package com.eypasoft.euframe.commerce.settlement.domain;

import com.eypasoft.euframe.commerce.domain.WithdrawalStatus;
import com.eypasoft.euframe.common.exception.BusinessException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

/**
 * 一笔店铺提现：店主申请；平台管理员取收款账户、开始打款（认领），人工转账后登记流水号，或驳回；
 * 认领之前店主可以撤回。
 *
 * <p>申请时快照收款账户（{@link SealedPayoutAccount}，密文 + 打码）：平台打款看的是申请那一刻的账户，
 * 店主事后改账户不影响在途的这一笔。能不能申请这么多（不超过可提现、不低于下限、同时只能一笔）由应用层在锁住店铺后判断。</p>
 *
 * <p>认领之后只有这位管理员能登记打款或驳回：人工转账在系统外，别人看不到它转没转，
 * 换一个人来驳回或再打一次，都可能让同一笔钱打两次。</p>
 */
public final class MerchantWithdrawal {

    public static final long UNSAVED_ID = 0L;
    public static final int PAYMENT_REFERENCE_MAX_LENGTH = 100;
    public static final int REJECT_REASON_MAX_LENGTH = 300;

    private final long id;
    private final String withdrawalNo;
    private final long merchantId;
    private final BigDecimal amount;
    private final SealedPayoutAccount payout;
    private final long requestedBy;
    private final Instant requestedAt;
    private WithdrawalStatus status;
    private Long handledBy;
    private Instant processingAt;
    private Instant closedAt;
    private String paymentReference;
    private String rejectReason;

    private MerchantWithdrawal(long id, String withdrawalNo, long merchantId, BigDecimal amount, WithdrawalStatus status,
                               SealedPayoutAccount payout, long requestedBy, Instant requestedAt, Long handledBy,
                               Instant processingAt, Instant closedAt, String paymentReference, String rejectReason) {
        this.id = id;
        this.withdrawalNo = Objects.requireNonNull(withdrawalNo, "withdrawalNo");
        this.merchantId = merchantId;
        this.amount = Objects.requireNonNull(amount, "amount");
        this.status = Objects.requireNonNull(status, "status");
        this.payout = Objects.requireNonNull(payout, "payout");
        this.requestedBy = requestedBy;
        this.requestedAt = Objects.requireNonNull(requestedAt, "requestedAt");
        this.handledBy = handledBy;
        this.processingAt = processingAt;
        this.closedAt = closedAt;
        this.paymentReference = paymentReference;
        this.rejectReason = rejectReason;
    }

    /**
     * 店主申请提现。金额必须为正、至多两位小数。
     *
     * @param payout 申请这一刻的收款账户快照
     */
    public static MerchantWithdrawal request(String withdrawalNo, long merchantId, BigDecimal amount,
                                             SealedPayoutAccount payout, long requestedBy, Instant now) {
        if (amount == null || amount.signum() <= 0) {
            throw new BusinessException(400, "commerce.withdrawal.amount_invalid", "提现金额必须大于 0");
        }
        if (amount.stripTrailingZeros().scale() > 2) {
            throw new BusinessException(400, "commerce.withdrawal.amount_invalid", "提现金额最多两位小数");
        }
        return new MerchantWithdrawal(UNSAVED_ID, withdrawalNo, merchantId, amount.setScale(2),
                WithdrawalStatus.REQUESTED, payout, requestedBy, now, null, null, null, null, null);
    }

    /** 从存储重建。适配器专用。 */
    public static MerchantWithdrawal rehydrate(long id, String withdrawalNo, long merchantId, BigDecimal amount,
                                               WithdrawalStatus status, SealedPayoutAccount payout, long requestedBy,
                                               Instant requestedAt, Long handledBy, Instant processingAt,
                                               Instant closedAt, String paymentReference, String rejectReason) {
        if (id <= 0) throw new IllegalArgumentException("rehydrated withdrawal needs a persisted id");
        return new MerchantWithdrawal(id, withdrawalNo, merchantId, amount, status, payout, requestedBy, requestedAt,
                handledBy, processingAt, closedAt, paymentReference, rejectReason);
    }

    /**
     * 平台管理员开始打款（认领）：此后店主不能撤回，只有这位管理员能登记打款或驳回。
     * 同一位管理员再取一次是允许的（比如转账页面关掉了），不改变什么。
     */
    public void startPayout(long adminUserId, Instant now) {
        if (status == WithdrawalStatus.PROCESSING) {
            requireHandler(adminUserId);
            return;
        }
        requireStatus(WithdrawalStatus.REQUESTED, "开始打款");
        this.status = WithdrawalStatus.PROCESSING;
        this.handledBy = adminUserId;
        this.processingAt = Objects.requireNonNull(now, "now");
    }

    /** 已人工转账：登记打款流水号或备注，核账凭它。只有认领它的管理员能登记。 */
    public void markPaid(long adminUserId, String reference, Instant now) {
        if (status == WithdrawalStatus.REQUESTED) {
            throw new BusinessException(409, "commerce.withdrawal.not_processing", "请先取收款账户、开始打款，再登记");
        }
        requireStatus(WithdrawalStatus.PROCESSING, "登记打款");
        requireHandler(adminUserId);
        this.paymentReference = requireText(reference, PAYMENT_REFERENCE_MAX_LENGTH,
                "commerce.withdrawal.reference_required", "请填写打款流水号或备注");
        close(WithdrawalStatus.PAID, now);
    }

    /**
     * 驳回：原因写给店主，钱回到可提现。还在排队的哪位管理员都能驳回；已经开始打款的，只有认领它的管理员能驳回——
     * 只有经办人知道钱转没转出去。
     */
    public void reject(long adminUserId, String reason, Instant now) {
        if (status == WithdrawalStatus.PROCESSING) {
            requireHandler(adminUserId);
        } else {
            requireStatus(WithdrawalStatus.REQUESTED, "驳回");
        }
        this.rejectReason = requireText(reason, REJECT_REASON_MAX_LENGTH, "commerce.withdrawal.reason_required",
                "请写明驳回原因");
        this.handledBy = adminUserId;
        close(WithdrawalStatus.REJECTED, now);
    }

    /** 店主撤回：平台开始打款之前才撤得回。 */
    public void cancel(Instant now) {
        if (status == WithdrawalStatus.PROCESSING) {
            throw new BusinessException(409, "commerce.withdrawal.processing", "平台已经开始打款，不能撤回");
        }
        requireStatus(WithdrawalStatus.REQUESTED, "撤回");
        close(WithdrawalStatus.CANCELLED, now);
    }

    public long id() {
        return id;
    }

    public String withdrawalNo() {
        return withdrawalNo;
    }

    public long merchantId() {
        return merchantId;
    }

    public BigDecimal amount() {
        return amount;
    }

    public WithdrawalStatus status() {
        return status;
    }

    public SealedPayoutAccount payout() {
        return payout;
    }

    public long requestedBy() {
        return requestedBy;
    }

    public Instant requestedAt() {
        return requestedAt;
    }

    /** 经办人：认领或驳回它的平台管理员；还在排队、或店主撤回的为 null。 */
    public Long handledBy() {
        return handledBy;
    }

    /** 开始打款（认领）的时刻；没认领过为 null。 */
    public Instant processingAt() {
        return processingAt;
    }

    /** 办结（打款、驳回或撤回）的时刻；还没办结为 null。 */
    public Instant closedAt() {
        return closedAt;
    }

    public String paymentReference() {
        return paymentReference;
    }

    public String rejectReason() {
        return rejectReason;
    }

    private void close(WithdrawalStatus target, Instant now) {
        this.status = target;
        this.closedAt = Objects.requireNonNull(now, "now");
    }

    private void requireStatus(WithdrawalStatus expected, String action) {
        if (status != expected) {
            throw new BusinessException(409, "commerce.withdrawal.invalid_transition", "这笔提现已经办结，不能再" + action);
        }
    }

    private void requireHandler(long adminUserId) {
        if (handledBy == null || handledBy != adminUserId) {
            throw new BusinessException(409, "commerce.withdrawal.taken_by_other",
                    "这笔提现正由管理员 #" + handledBy + " 打款，只有这位管理员能登记打款或驳回");
        }
    }

    private static String requireText(String value, int maxLength, String key, String message) {
        String trimmed = value == null ? "" : value.strip();
        if (trimmed.isEmpty()) throw new BusinessException(400, key, message);
        if (trimmed.length() > maxLength) {
            throw new BusinessException(400, key, message + "（最多 " + maxLength + " 字）");
        }
        return trimmed;
    }
}
