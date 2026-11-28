package com.eypasoft.euframe.commerce.payment.domain;

import com.eypasoft.euframe.common.utils.RsaKeyMaterial;
import java.nio.charset.StandardCharsets;
import java.security.Signature;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.TreeMap;

/** Epay V2 SHA256WithRSA signatures over sorted, unencoded, nonempty scalar fields. */
public final class EpaySigner {
    public static final long MAX_CLOCK_SKEW_SECONDS = 300;
    private EpaySigner() { }

    public static String sign(Map<String, String> params, String privateKey) {
        try {
            Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initSign(RsaKeyMaterial.privateKey(privateKey));
            signature.update(canonical(params).getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(signature.sign());
        } catch (Exception invalid) {
            throw new IllegalArgumentException("Unable to sign Epay request");
        }
    }

    public static boolean verify(Map<String, String> params, String signed, String publicKey) {
        if (signed == null || signed.isBlank() || signed.length() > 2048) return false;
        try {
            Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initVerify(RsaKeyMaterial.publicKey(publicKey));
            signature.update(canonical(params).getBytes(StandardCharsets.UTF_8));
            return signature.verify(Base64.getDecoder().decode(signed));
        } catch (Exception invalid) {
            return false;
        }
    }

    /** Reject stale, unsigned and V1 messages before interpreting their payment state. */
    public static boolean verifyMessage(Map<String, String> params, String publicKey) {
        if (!"RSA".equals(params.get("sign_type"))) return false;
        try {
            String timestamp = params.get("timestamp");
            if (timestamp == null || !timestamp.matches("[0-9]{10}")) return false;
            long difference = Instant.now().getEpochSecond() - Long.parseLong(timestamp);
            return Math.abs(difference) <= MAX_CLOCK_SKEW_SECONDS && verify(params, params.get("sign"), publicKey);
        } catch (NumberFormatException invalid) {
            return false;
        }
    }

    private static String canonical(Map<String, String> params) {
        Map<String, String> sorted = new TreeMap<>();
        params.forEach((key, value) -> {
            if (!"sign".equals(key) && !"sign_type".equals(key) && value != null && !value.trim().isEmpty()) sorted.put(key, value);
        });
        return sorted.entrySet().stream().map(entry -> entry.getKey() + "=" + entry.getValue())
                .collect(java.util.stream.Collectors.joining("&"));
    }
}
