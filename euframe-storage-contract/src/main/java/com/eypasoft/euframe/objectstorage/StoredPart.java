package com.eypasoft.euframe.objectstorage;

import java.time.Instant;

/**
 * provider 侧已持久化的一个分片。
 *
 * @param partNumber 分片编号（从 1 开始）
 * @param byteSize   实际字节数
 * @param etag       provider 返回的分片校验标识（可为 null）
 * @param uploadedAt 上传时间（provider 未提供时可为 null）
 */
public record StoredPart(int partNumber, long byteSize, String etag, Instant uploadedAt) {

    public StoredPart {
        if (partNumber < 1) throw new IllegalArgumentException("partNumber must be >= 1");
        if (byteSize <= 0) throw new IllegalArgumentException("byteSize must be positive");
        etag = etag == null || etag.isBlank() ? null : etag.trim();
    }
}
