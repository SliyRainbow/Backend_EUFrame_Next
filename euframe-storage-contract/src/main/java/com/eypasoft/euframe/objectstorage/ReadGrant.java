package com.eypasoft.euframe.objectstorage;

import java.time.Instant;

/**
 * 短期读取授权。与 {@link PartUploadGrant} 同样的安全约束：
 * 只含短期 URL 与过期时间，不含任何长期凭据；不落库、不进日志。
 */
public record ReadGrant(String url, Instant expiresAt) {

    public ReadGrant {
        if (url == null || url.isBlank()) throw new IllegalArgumentException("url must not be blank");
        if (expiresAt == null) throw new IllegalArgumentException("expiresAt must not be null");
    }
    @Override public String toString() { return "ReadGrant[expiresAt=" + expiresAt + "]"; }

}
