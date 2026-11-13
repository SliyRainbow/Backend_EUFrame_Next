package com.eypasoft.euframe.commerce.payment.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * 易支付 V1 协议的无状态签名工具。
 *
 * <p>排除 sign、sign_type 及空值后，参数按键排序，以原始值组成查询串并直接拼接商户密钥，
 * 计算小写 MD5。URL 编码仅用于请求地址，验签使用常量时间比较。</p>
 */
public final class EpaySigner {

    private EpaySigner() {
    }

    /** 对参数集签名。 */
    public static String sign(Map<String, String> params, String key) {
        return md5Hex(canonical(params) + key);
    }

    /** 验签。常量时间比较：比对时长不泄露签名前缀的匹配位置。 */
    public static boolean verify(Map<String, String> params, String sign, String key) {
        if (sign == null || sign.isBlank()) return false;
        String expected = sign(params, key);
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                sign.trim().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8));
    }

    /** 字典序 + 剔除 sign/sign_type + 剔除空值。值保持原始形态，不做 URL 编码（见类注释）。 */
    private static String canonical(Map<String, String> params) {
        Map<String, String> sorted = new TreeMap<>();
        params.forEach((k, v) -> {
            if (!"sign".equals(k) && !"sign_type".equals(k) && v != null && !v.isEmpty()) {
                sorted.put(k, v);
            }
        });
        StringBuilder canonical = new StringBuilder();
        sorted.forEach((k, v) -> {
            if (canonical.length() > 0) canonical.append('&');
            canonical.append(k).append('=').append(v);
        });
        return canonical.toString();
    }

    private static String md5Hex(String input) {
        try {
            byte[] digest = MessageDigest.getInstance("MD5").digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            // MD5 是 Java 平台保证存在的算法，到这里只能是运行环境损坏
            throw new IllegalStateException("MD5 unavailable", e);
        }
    }
}
