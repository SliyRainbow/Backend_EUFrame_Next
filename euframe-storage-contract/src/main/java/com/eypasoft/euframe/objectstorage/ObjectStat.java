package com.eypasoft.euframe.objectstorage;

import java.time.Instant;

/**
 * 对象元信息（HEAD 结果）。
 *
 * @param byteSize     对象字节数
 * @param contentType  provider 记录的 MIME（可为 null）
 * @param etag         对象 ETag（可为 null）
 * @param lastModified 最后修改时间（可为 null）
 */
public record ObjectStat(long byteSize, String contentType, String etag, Instant lastModified) {

    public ObjectStat {
        if (byteSize < 0) throw new IllegalArgumentException("byteSize must not be negative");
    }
}
