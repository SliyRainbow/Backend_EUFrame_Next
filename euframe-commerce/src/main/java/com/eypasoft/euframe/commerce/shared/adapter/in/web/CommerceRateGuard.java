package com.eypasoft.euframe.commerce.shared.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RequestRateLimiter;
import org.springframework.stereotype.Component;

/**
 * 商城敏感操作的用户级频率限制，超限返回 429。
 *
 * <p>覆盖支付核对、结算下单、支付链接和充值发起，限制外部通道调用量及待支付库存占用。</p>
 */
@Component
public class CommerceRateGuard {

    private static final long ONE_MINUTE_SECONDS = 60L;
    private static final long ONE_HOUR_SECONDS = 3600L;

    static final int CHANNEL_QUERIES_PER_MINUTE = 10;
    static final int CHECKOUTS_PER_HOUR = 20;
    static final int CASH_PAYMENTS_PER_HOUR = 30;
    static final int RECHARGES_PER_HOUR = 20;

    private final RequestRateLimiter limiter;

    public CommerceRateGuard(RequestRateLimiter limiter) {
        this.limiter = limiter;
    }

    /** 向支付通道查单前调用。 */
    public void beforeChannelQuery(long userId) {
        require("commerce:channel-query:user:" + userId, CHANNEL_QUERIES_PER_MINUTE, ONE_MINUTE_SECONDS,
                "操作太频繁，请稍后再查询支付结果");
    }

    /** 结算下单前调用。 */
    public void beforeCheckout(long userId) {
        require("commerce:checkout:user:" + userId, CHECKOUTS_PER_HOUR, ONE_HOUR_SECONDS,
                "下单太频繁，请先支付或取消已有的待付款订单");
    }

    /** 发起现金支付前调用。 */
    public void beforeCashPayment(long userId) {
        require("commerce:cash-payment:user:" + userId, CASH_PAYMENTS_PER_HOUR, ONE_HOUR_SECONDS,
                "支付发起太频繁，请稍后再试");
    }

    /** 发起充值前调用。 */
    public void beforeRecharge(long userId) {
        require("commerce:recharge:user:" + userId, RECHARGES_PER_HOUR, ONE_HOUR_SECONDS,
                "充值太频繁，请稍后再试");
    }

    private void require(String key, int limit, long windowSeconds, String message) {
        if (!limiter.tryAcquire(key, limit, windowSeconds)) {
            throw new BusinessException(429, "commerce.rate_limited", message);
        }
    }
}
