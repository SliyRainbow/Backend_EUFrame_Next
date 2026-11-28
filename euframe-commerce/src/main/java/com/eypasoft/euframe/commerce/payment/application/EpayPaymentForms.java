package com.eypasoft.euframe.commerce.payment.application;

import com.eypasoft.euframe.common.model.OnlinePaymentChannel;

import com.eypasoft.euframe.commerce.payment.domain.EpaySigner;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider.EpaySettings;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * {@link PaymentService} 与 {@link WalletRechargeService} 共用的通道链接构造和金额校验工具。
 */
final class EpayPaymentForms {

    private EpayPaymentForms() {
    }

    /** Builds a POST form with signed raw fields; browser form encoding happens only during submission. */
    static PaymentForm build(EpaySettings settings, String notifyUrl, String returnUrl,
                              String payNo, String name, BigDecimal money, OnlinePaymentChannel channel) {
        Map<String, String> params = new LinkedHashMap<>();
        requireChannel(settings, channel);
        params.put("pid", settings.pid());
        params.put("type", channel == OnlinePaymentChannel.ALIPAY ? "alipay" : "wxpay");
        params.put("out_trade_no", payNo);
        params.put("notify_url", notifyUrl);
        params.put("return_url", returnUrl);
        params.put("name", name);
        params.put("money", money.toPlainString());
        params.put("timestamp", Long.toString(java.time.Instant.now().getEpochSecond()));
        params.put("sign", EpaySigner.sign(params, settings.merchantPrivateKey()));
        params.put("sign_type", "RSA");
        return new PaymentForm(settings.endpoint("api/pay/submit"), "POST", params);
    }

    static void requireChannel(EpaySettings settings, OnlinePaymentChannel channel) {
        if (channel == null) throw new com.eypasoft.euframe.common.exception.BusinessException(
                400, "commerce.payment.channel_required", "请选择在线支付渠道");
        if (!settings.channels().contains(channel)) throw new com.eypasoft.euframe.common.exception.BusinessException(
                409, "commerce.payment.channel_unavailable", "该支付渠道当前不可用，请重新选择");
    }

    /** 通知金额与账面金额比对：渠道报文是字符串，缺失/解析失败都算不符。 */
    static boolean amountMatches(BigDecimal expected, String money) {
        if (money == null || !money.matches("[0-9]{1,17}(\\.[0-9]{1,2})?")) return false;
        try {
            return new BigDecimal(money).compareTo(expected) == 0;
        } catch (NumberFormatException unparsable) {
            return false;
        }
    }
}
