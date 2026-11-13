package com.eypasoft.euframe.user.api;

/**
 * 订单、充值、退款及商户积分结算使用的钱包契约。
 *
 * <p>{@link #refundPoints} 退回订单已扣积分，{@link #settlePoints} 将订单积分结算给店主；
 * 成长奖励和管理员调整使用各自用例。业务键保证跨进程重试仅入账一次。</p>
 */
public interface WalletPayment {

    /**
     * 扣减买家积分。
     *
     * @param businessType 流水业务类型（如 ORDER_PAYMENT），与 businessKey 一起构成幂等判定
     * @param businessKey  幂等键（订单单号）；同一键重放与首次参数不一致时是 409
     * @throws com.eypasoft.euframe.common.exception.BusinessException
     *         余额不足（400 wallet.balance_insufficient）、键冲突（409）等
     */
    void debitPoints(long userId, long amount, String businessType, String businessKey, String description);

    /**
     * 扣减买家现金余额（商城订单结算）。幂等协议与 {@link #debitPoints} 相同。
     * 余额不足是 400 wallet.balance_insufficient，直接透传给买家。
     */
    void debitBalance(long userId, java.math.BigDecimal amount, String businessType, String businessKey,
                      String description);

    /**
     * 余额入账：余额充值结算，或商城售后把买家用余额付的钱退回去。
     * 幂等键是充值单号或退款单号：重复通知、补单、重复退款都不重复入账。
     */
    void creditBalance(long userId, java.math.BigDecimal amount, String businessType, String businessKey,
                       String description);

    /**
     * 退回买家为订单付出的积分（商城售后退款）。幂等键是退款单号，协议与 {@link #debitPoints} 相同。
     *
     * @param amount 必须为正
     */
    void refundPoints(long userId, long amount, String businessType, String businessKey, String description);

    /**
     * 商城结算：把买家为一张已完成订单付出的积分记给店主（积分付款不抽成）。
     * 幂等键由调用方按订单派生、且不与店主自己的扣款键相撞（店主也可能在自己店里买过东西）。
     *
     * @param amount 必须为正
     */
    void settlePoints(long userId, long amount, String businessType, String businessKey, String description);
}
