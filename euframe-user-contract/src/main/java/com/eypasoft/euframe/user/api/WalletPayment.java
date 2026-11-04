package com.eypasoft.euframe.user.api;

/**
 * 钱包支付契约：commerce（商城）结算订单、充值入账与售后退款的唯一入口；
 * 系统商城（用户模块的装扮）也只经它扣积分、扣余额，两边共用同一个钱包与同一套幂等协议。
 *
 * <p>只暴露商城用得到的几件事：扣积分、扣余额、余额入账、退回积分、结算积分。commerce 不能凭空给人加积分
 * （那是成长/管理员的语义）：{@link #refundPoints} 只用来把买家为订单付出的积分退回去，
 * {@link #settlePoints} 只用来把它们记给卖出这张单的店主——积分只在人与人之间转手，不凭空产生。
 * 接口按调用方需要的最小集合切分，比把 {@code UserWalletService} 整个暴露成契约安全。</p>
 *
 * <p>幂等：{@code businessKey}（订单单号）保证同一笔扣款重放只入账一次——
 * 支付重试、超时重发都依赖它，跨进程的重复调用不会产生第二条流水。</p>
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
