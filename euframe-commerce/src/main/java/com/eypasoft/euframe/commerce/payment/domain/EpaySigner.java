package com.eypasoft.euframe.commerce.payment.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * 彩虹易支付（EPay）的签名器。纯函数，无状态。
 *
 * <p>协议规定（以网关官方 V1 SDK 的 {@code getSign} 与旧版文档为准）：除
 * {@code sign}/{@code sign_type} 外所有非空参数按 key 字典序拼成
 * {@code k1=v1&k2=v2}，<strong>参数值不做 URL 编码</strong>——编码只发生在最终
 * 组装跳转 URL 时（SDK 里是 {@code http_build_query}），签名串里必须是原始值，
 * 否则网关按原始值重算永远对不上。末尾直接拼接商户密钥（无分隔符）后取 MD5 小写。
 *
 * <p>MD5 在密码学上早已不安全，但它是该协议唯一规定的算法——这不是我们的选择，
 * 能做的是验签时用常量时间比较，不让逐字节的前缀匹配时长泄露信息。</p>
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
