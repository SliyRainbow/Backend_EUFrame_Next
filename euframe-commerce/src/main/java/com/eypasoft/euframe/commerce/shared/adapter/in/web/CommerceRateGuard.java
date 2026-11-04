package com.eypasoft.euframe.commerce.shared.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RequestRateLimiter;
import org.springframework.stereotype.Component;

/**
 * 商城里几个会被连点、被脚本刷的接口的频率上限，按用户计，超了是 429。
 *
 * <ul>
 *   <li><b>向支付通道查单</b>（「我已支付」「我已充值」、取消订单）：每次都是一次最长 10 秒的网络请求，
 *       刷起来既拖慢支付通道，也会占住服务线程。</li>
 *   <li><b>结算下单</b>：每张待付订单都扣着库存，30 分钟后才放回；不限次数，一个人就能把热门商品的库存
 *       全部占住，让别人买不到。</li>
 *   <li><b>发起现金支付</b>：每次都开一个新的支付链接，开之前还要向通道逐一核实旧链接。</li>
 *   <li><b>发起充值</b>：每次都新建一张充值单。</li>
 * </ul>
 *
 * <p>阈值远高于正常使用：正常买家一小时下不了二十单，也不会一分钟点十次「我已支付」。</p>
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
