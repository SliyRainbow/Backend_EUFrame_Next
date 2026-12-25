package com.eypasoft.euframe.commerce.settlement.application.port.out;

import com.eypasoft.euframe.commerce.settlement.domain.MerchantSettlement;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** 商户结算的持久化出站端口。 */
public interface SettlementPersistencePort {

    /** 新建。撞 {@code uk_merchant_settlement_order} 说明这张单已经结算过。 */
    MerchantSettlement save(MerchantSettlement settlement);

    /**
     * 可以结算的单：已完成、还没结算、收货早于 {@code receivedBefore}、没有进行中的售后，先收货的在前，
     * 至多 {@code limit} 张。走 {@code idx_shop_order_unsettled}（只收已完成未结算的单）。
     */
    List<Long> findSettleableOrderIds(Instant receivedBefore, int limit);

    /** 店铺的结算记录，新的在前。 */
    PageResult<MerchantSettlement> findByMerchant(long merchantId, PageWindow window);

    /** 店铺累计结算了多少。 */
    SettledTotals settledTotalsOf(long merchantId);

    /** 店铺还没结算的进账：已付款、没取消、没退款、还没结算的单（钱与积分分开算）。 */
    PendingTotals pendingTotalsOf(long merchantId);

    /**
     * @param grossAmount      余额与现金单的累计成交额
     * @param commissionAmount 累计抽成
     * @param netAmount        累计所得
     * @param points           累计记给店主的积分
     * @param orders           累计结算的单数
     */
    record SettledTotals(BigDecimal grossAmount, BigDecimal commissionAmount, BigDecimal netAmount, long points,
                         long orders) { }

    record PendingTotals(BigDecimal amount, long points) { }
}
