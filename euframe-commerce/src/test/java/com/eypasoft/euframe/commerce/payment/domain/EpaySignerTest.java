package com.eypasoft.euframe.commerce.payment.domain;

import com.eypasoft.euframe.testsupport.PaymentTestKeys;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;

class EpaySignerTest {
    @Test
    void canonicalRsaSignaturesCoverUnencodedValuesAndIgnoreEmptyAndSignatureFields() throws Exception {
        var params = new LinkedHashMap<String, String>();
        params.put("name", "订单 & A+B");
        params.put("money", "1.00");
        params.put("pid", "1000");
        params.put("empty", "");
        params.put("blank", " \t\r\n");
        params.put("sign_type", "RSA");
        String signature = EpaySigner.sign(params, PaymentTestKeys.MERCHANT_PRIVATE);
        var independent = java.security.Signature.getInstance("SHA256withRSA");
        independent.initVerify(com.eypasoft.euframe.common.utils.RsaKeyMaterial.publicKey(PaymentTestKeys.MERCHANT_PUBLIC));
        independent.update("money=1.00&name=订单 & A+B&pid=1000".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertThat(independent.verify(java.util.Base64.getDecoder().decode(signature))).isTrue();
        assertThat(EpaySigner.verify(params, signature, PaymentTestKeys.MERCHANT_PUBLIC)).isTrue();
        assertThat(EpaySigner.verify(params, signature, PaymentTestKeys.PLATFORM_PUBLIC)).isFalse();
        params.put("money", "2.00");
        assertThat(EpaySigner.verify(params, signature, PaymentTestKeys.MERCHANT_PUBLIC)).isFalse();
    }

    @Test
    void onlyRecentRsaPlatformMessagesAreAcceptedIncludingExtensionFields() {
        var params = new LinkedHashMap<>(Map.of("pid", "1000", "timestamp", Long.toString(Instant.now().getEpochSecond()),
                "sign_type", "RSA", "extension", "value"));
        params.put("sign", EpaySigner.sign(params, PaymentTestKeys.PLATFORM_PRIVATE));
        assertThat(EpaySigner.verifyMessage(params, PaymentTestKeys.PLATFORM_PUBLIC)).isTrue();
        params.put("extension", "changed");
        assertThat(EpaySigner.verifyMessage(params, PaymentTestKeys.PLATFORM_PUBLIC)).isFalse();
        params.put("timestamp", "1600000000");
        params.put("sign", EpaySigner.sign(params, PaymentTestKeys.PLATFORM_PRIVATE));
        assertThat(EpaySigner.verifyMessage(params, PaymentTestKeys.PLATFORM_PUBLIC)).isFalse();
        params.put("sign_type", "MD5");
        assertThat(EpaySigner.verifyMessage(params, PaymentTestKeys.PLATFORM_PUBLIC)).isFalse();
    }
}
