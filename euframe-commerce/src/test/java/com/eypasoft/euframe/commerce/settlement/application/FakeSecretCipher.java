package com.eypasoft.euframe.commerce.settlement.application;

import com.eypasoft.euframe.common.service.SecretCipher;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 可逆、绑用途的假加密：密文是「密钥代号 + 用途 + 明文」的 Base64 编码。足以钉住真实现的两条约定——
 * 用途不对解不开（A 店的密文贴到 B 店那一行没用），以及换了密钥之后旧密文要重新加密
 * （{@link #rotateTo} 之后，旧代号的密文仍解得开，新加密的带新代号）。
 */
public final class FakeSecretCipher implements SecretCipher {

    /** 无填充的 URL 安全字母表里没有 {@code : ; =}，它们才能拿来当分隔符。 */
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    private String keyId = "k1";
    private boolean rotating;

    /** 换到新密钥：此后加密用新代号，并报告「正在轮换」。 */
    public FakeSecretCipher rotateTo(String newKeyId) {
        this.keyId = newKeyId;
        this.rotating = true;
        return this;
    }

    /** 密文是用哪把密钥加密的。 */
    public static String keyIdOf(String encrypted) {
        return encrypted.substring(0, encrypted.indexOf(':'));
    }

    @Override
    public String encrypt(String purpose, Map<String, String> secrets) {
        if (secrets.isEmpty()) return "";
        String body = secrets.entrySet().stream()
                .map(entry -> encode(entry.getKey()) + "=" + encode(entry.getValue()))
                .collect(Collectors.joining(";"));
        return keyId + ":" + encode(purpose) + ":" + body;
    }

    @Override
    public Map<String, String> decrypt(String purpose, String encrypted) {
        if (encrypted.isEmpty()) return Map.of();
        String[] parts = encrypted.split(":", 3);
        if (!decode(parts[1]).equals(purpose)) {
            throw new IllegalStateException("ciphertext was sealed for another purpose");
        }
        Map<String, String> secrets = new LinkedHashMap<>();
        for (String pair : parts[2].split(";")) {
            String[] entry = pair.split("=", 2);
            secrets.put(decode(entry[0]), decode(entry[1]));
        }
        return secrets;
    }

    @Override
    public boolean rotationConfigured() {
        return rotating;
    }

    @Override
    public String reencryptIfRequired(String purpose, String encrypted) {
        Map<String, String> plaintext = decrypt(purpose, encrypted);
        return encrypted.isEmpty() || keyIdOf(encrypted).equals(keyId) ? encrypted : encrypt(purpose, plaintext);
    }

    private static String encode(String value) {
        return ENCODER.encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private static String decode(String value) {
        return new String(DECODER.decode(value), StandardCharsets.UTF_8);
    }
}
