package com.eypasoft.euframe.commerce.settlement.application.port.out;

import com.eypasoft.euframe.commerce.domain.WithdrawalStatus;
import com.eypasoft.euframe.commerce.settlement.domain.MerchantWithdrawal;
import com.eypasoft.euframe.commerce.settlement.domain.SealedPayoutAccount;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;

import java.math.BigDecimal;
import java.util.Optional;

/** 店铺收款账户与提现的持久化出站端口。存取的都是封存后的账户（密文 + 打码），明文不经过这里。 */
public interface PayoutPersistencePort {

    Optional<SealedPayoutAccount> findAccount(long merchantId);

    /** 一家店一份：新建或整份替换。 */
    SealedPayoutAccount saveAccount(long merchantId, SealedPayoutAccount account);

    /** 新建或更新。新建撞 {@code uk_merchant_withdrawal_pending} 说明这家店已有一笔待处理的提现。 */
    MerchantWithdrawal save(MerchantWithdrawal withdrawal);

    Optional<MerchantWithdrawal> findWithdrawal(long withdrawalId);

    /** 锁住再读：改提现状态（认领、登记、驳回、撤回）都走这里，同一笔的并发操作排队。 */
    Optional<MerchantWithdrawal> findWithdrawalForUpdate(long withdrawalId);

    /** 店铺的提现，新的在前。 */
    PageResult<MerchantWithdrawal> findWithdrawalsByMerchant(long merchantId, PageWindow window);

    /**
     * 平台按状态看提现。排队与打款中的先申请的在前（按先来后到处理），办结的新的在前。
     * 走 {@code idx_merchant_withdrawal_status}。
     */
    PageResult<MerchantWithdrawal> findWithdrawalsByStatus(WithdrawalStatus status, PageWindow window);

    /** 按状态统计提现数量。走 {@code idx_merchant_withdrawal_status}。 */
    long countWithdrawalsByStatus(WithdrawalStatus status);

    /** 店铺占着余额的提现：还没办结的（排队与打款中）、已经打出去的。 */
    WithdrawalTotals withdrawalTotalsOf(long merchantId);

    record WithdrawalTotals(BigDecimal withdrawing, BigDecimal paid) { }
}
