package com.eypasoft.euframe.commerce.payment.domain;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class EpaySignerTest {

    private static final String KEY = "test-merchant-key";

    private static Map<String, String> params() {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("pid", "1001");
        params.put("out_trade_no", "202609200001-a1b2c3d4");
        params.put("notify_url", "https://example.com/api/commerce/payments/epay/notify");
        params.put("name", "亚克力立牌");
        params.put("money", "39.90");
        return params;
    }

    @Test
    void signingIsDeterministicAndOrderIndependent() {
        Map<String, String> shuffled = new LinkedHashMap<>();
        shuffled.put("money", "39.90");
        shuffled.put("name", "亚克力立牌");
        shuffled.put("out_trade_no", "202609200001-a1b2c3d4");
        shuffled.put("notify_url", "https://example.com/api/commerce/payments/epay/notify");
        shuffled.put("pid", "1001");

        // 参数顺序不影响签名：字典序是协议的一部分
        assertThat(EpaySigner.sign(shuffled, KEY)).isEqualTo(EpaySigner.sign(params(), KEY));
    }

    @Test
    void verificationAcceptsWhatWeSign() {
        // 渠道回包的参数集与发起时不同（多 trade_no/trade_status）：验签是对回包全部参数算的
        Map<String, String> params = params();
        params.put("trade_no", "2026092122001400001");
        params.put("trade_status", "TRADE_SUCCESS");
        String sign = EpaySigner.sign(params, KEY);
        params.put("sign", sign);
        params.put("sign_type", "MD5");

        assertThat(EpaySigner.verify(params, sign, KEY)).isTrue();
    }

    @Test
    void tamperedParamsFailVerification() {
        Map<String, String> params = params();
        String sign = EpaySigner.sign(params, KEY);
        // 改掉金额：验签必须失败——否则通知方可以少付多结
        params.put("money", "0.01");

        assertThat(EpaySigner.verify(params, sign, KEY)).isFalse();
        // 错的密钥也一样
        assertThat(EpaySigner.verify(params(), sign, "another-key")).isFalse();
        // 空签名
        assertThat(EpaySigner.verify(params(), null, KEY)).isFalse();
        assertThat(EpaySigner.verify(params(), "  ", KEY)).isFalse();
    }

    @Test
    void emptyValuesAndSignFieldsAreExcluded() {
        Map<String, String> withEmpty = params();
        withEmpty.put("type", "");
        withEmpty.put("sign", "whatever");
        withEmpty.put("sign_type", "MD5");

        // 空值与 sign/sign_type 不参与签名：带上它们结果不变
        assertThat(EpaySigner.sign(withEmpty, KEY)).isEqualTo(EpaySigner.sign(params(), KEY));
    }

    @Test
    void signatureUsesRawValuesWithoutUrlEncoding() {
        // 已知答案测试（KAT）：签名串是原始值拼接，不做 URL 编码。
        // 期望值的来源是协议本身（网关官方 SDK 的 getSign），用 md5sum 离线算出：
        //   printf '%s' 'a=1&b=2KEY' | md5sum
        assertThat(EpaySigner.sign(Map.of("a", "1", "b", "2"), "KEY"))
                .isEqualTo("c5b3153ba616141a0bf58e29ad4cbb3f");
        // 含中文（需要编码的字符）时同样用原始值：
        //   printf '%s' 'money=39.90&name=亚克力立牌KEY' | md5sum
        assertThat(EpaySigner.sign(Map.of("money", "39.90", "name", "亚克力立牌"), "KEY"))
                .isEqualTo("3b7866ad8a0bc21e28d1f98829664e37");
    }
}
