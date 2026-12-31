package com.eypasoft.euframe.commerce.application.port.in;

import com.eypasoft.euframe.commerce.domain.PayoutMethod;
import com.eypasoft.euframe.commerce.domain.WithdrawalStatus;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * 平台给店铺打款：看待处理的提现、认领并取出收款账户去人工打款、登记打款流水号，或驳回；以及看一家店的钱。
 *
 * <p>与其它后台用例同一约定：处置人由调用方传入，权限由 Web 层把关（限 ADMIN），本接口只负责业务规则。</p>
 */
public interface ManageMerchantPayoutsUseCase {

    /** 提现，按状态（排队的是 REQUESTED，打款中的是 PROCESSING）：没办结的先申请的在前，办结的新的在前。 */
    PageResult<WithdrawalAdminView> withdrawals(WithdrawalStatus status, PageWindow window);

    /** 按状态统计提现申请数量，不装配店铺摘要视图。 */
    long countWithdrawals(WithdrawalStatus status);

    /**
     * 开始打款：认领这笔提现（此后店主不能撤回，只有这位管理员能登记打款或驳回），
     * 并取出去打款要用的收款账户明文（户名与完整账号）。每次取用都记日志：谁、哪一笔。
     * 同一位管理员可以再取；列表与详情里一律是打码后的账号。
     */
    WithdrawalPayout startPayout(long withdrawalId, long adminUserId);

    /** 已经人工转账：登记打款流水号或备注，核账凭它。只有认领它的管理员能登记。 */
    WithdrawalAdminView markPaid(long withdrawalId, long adminUserId, String paymentReference);

    /** 驳回：原因写给店主，钱回到可提现。已经开始打款的，只有认领它的管理员能驳回。 */
    WithdrawalAdminView reject(long withdrawalId, long adminUserId, String reason);

    /** 一家店的钱：累计结算所得与抽成、还没结算的、提现中、已提现、可提现。 */
    MerchantFundsView fundsOf(long merchantId);

    /**
     * 一笔提现（收款账户只露打码后的账号）。
     *
     * @param merchantName 店铺名；店铺查不到时为 null
     * @param handledBy    经办人（认领或驳回它的管理员）；还在排队、或店主撤回时为 null
     * @param processingAt 开始打款（认领）的时刻；没认领过为 null
     * @param closedAt     打款、驳回或撤回的时刻；还没办结为 null
     */
    record WithdrawalAdminView(long id, String withdrawalNo, long merchantId, String merchantName, BigDecimal amount,
                               WithdrawalStatus status, PayoutMethod payoutMethod, String accountMask, String bankName,
                               Instant requestedAt, Long handledBy, Instant processingAt, Instant closedAt,
                               String paymentReference, String rejectReason) { }

    /** 打款用：提现本身，加上申请那一刻收款账户的户名与完整账号。 */
    record WithdrawalPayout(WithdrawalAdminView withdrawal, String holderName, String accountNo) { }

    /**
     * 一家店的钱。
     *
     * @param pendingAmount 已付款、还没结算的钱（含还在路上的、售后中的）
     */
    record MerchantFundsView(BigDecimal settledNetAmount, BigDecimal settledCommissionAmount, long settledPoints,
                             long settledOrders, BigDecimal pendingAmount, long pendingPoints,
                             BigDecimal withdrawingAmount, BigDecimal withdrawnAmount, BigDecimal availableAmount) { }
}
