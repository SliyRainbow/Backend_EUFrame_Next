package com.eypasoft.euframe.objectstorage;

import java.time.Instant;
import java.util.Map;

/**
 * 单个分片的短期直传授权。只允许包含短期 URL、HTTP 方法、必要请求头
 * 与过期时间——绝不允许携带 AccessKey、Secret 或平台 Token。
 *
 * <p>授权 URL 不落数据库、不进日志、不进错误上报。</p>
 *
 * @param url           短期上传地址（HTTPS）
 * @param method        HTTP 方法（通常为 PUT）
 * @param headers       浏览器必须原样携带的请求头
 * @param contentLength 已绑定进签名的分片字节数
 * @param expiresAt     授权过期时间
 */
public record PartUploadGrant(
        String url,
        String method,
        Map<String, String> headers,
        long contentLength,
        Instant expiresAt
) {
    public PartUploadGrant {
        if (url == null || url.isBlank()) throw new IllegalArgumentException("url must not be blank");
        if (method == null || method.isBlank()) method = "PUT";
        headers = headers == null ? Map.of() : Map.copyOf(headers);
        if (contentLength <= 0) throw new IllegalArgumentException("contentLength must be positive");
        if (expiresAt == null) throw new IllegalArgumentException("expiresAt must not be null");
    }
}
