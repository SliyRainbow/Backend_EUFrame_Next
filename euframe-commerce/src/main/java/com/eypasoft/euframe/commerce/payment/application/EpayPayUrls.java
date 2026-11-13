package com.eypasoft.euframe.commerce.payment.application;

import com.eypasoft.euframe.commerce.payment.domain.EpaySigner;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider.EpaySettings;

import java.math.BigDecimal;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * {@link PaymentService} 与 {@link WalletRechargeService} 共用的通道链接构造和金额校验工具。
 */
final class EpayPayUrls {

    private EpayPayUrls() {
    }

    /** 跳转 URL：gateway + submit.php + 签名参数。金额单位元，两位小数。 */
    static String buildPayUrl(EpaySettings settings, String notifyUrl, String returnUrl,
                              String payNo, String name, BigDecimal money) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("pid", settings.pid());
        params.put("out_trade_no", payNo);
        params.put("notify_url", notifyUrl);
        params.put("return_url", returnUrl);
        params.put("name", name);
        params.put("money", money.toPlainString());
        params.put("sign", EpaySigner.sign(params, settings.key()));
        params.put("sign_type", "MD5");
        StringBuilder url = new StringBuilder(settings.endpoint("submit.php")).append("?");
        params.forEach((key, value) -> url.append(key).append('=')
                .append(URLEncoder.encode(value, StandardCharsets.UTF_8)).append('&'));
        return url.substring(0, url.length() - 1);
    }

    /** 通知金额与账面金额比对：渠道报文是字符串，缺失/解析失败都算不符。 */
    static boolean amountMatches(BigDecimal expected, String money) {
        if (money == null || money.isBlank()) return false;
        try {
            return new BigDecimal(money.trim()).compareTo(expected) == 0;
        } catch (NumberFormatException unparsable) {
            return false;
        }
    }
}
