package com.eypasoft.euframe.objectstorage;

import java.time.Duration;

/**
 * provider 的硬性约束，用于服务端计算分片布局与会话有效期。
 *
 * @param maxObjectSize      单对象最大字节数
 * @param minPartSize        最小分片大小（最后一片除外）
 * @param maxPartSize        最大分片大小
 * @param recommendedPartSize 建议分片大小（布局计算的起点）
 * @param maxParts           最大分片数量
 * @param uploadGrantTtl     分片上传授权的有效期
 * @param readGrantMaxTtl    读取授权允许的最长有效期
 */
public record StorageConstraints(
        long maxObjectSize,
        long minPartSize,
        long maxPartSize,
        long recommendedPartSize,
        int maxParts,
        Duration uploadGrantTtl,
        Duration readGrantMaxTtl
) {
    public StorageConstraints {
        if (maxObjectSize <= 0) throw new IllegalArgumentException("maxObjectSize must be positive");
        if (minPartSize <= 0 || maxPartSize < minPartSize) {
            throw new IllegalArgumentException("part size bounds are invalid");
        }
        if (recommendedPartSize < minPartSize || recommendedPartSize > maxPartSize) {
            throw new IllegalArgumentException("recommendedPartSize must lie within [minPartSize, maxPartSize]");
        }
        if (maxParts <= 0) throw new IllegalArgumentException("maxParts must be positive");
        if (Math.ceilDiv(maxObjectSize, (long) maxParts) > maxPartSize) {
            throw new IllegalArgumentException("maxObjectSize cannot be represented by the configured part limits");
        }
        if (uploadGrantTtl == null || uploadGrantTtl.isNegative() || uploadGrantTtl.isZero()) {
            throw new IllegalArgumentException("uploadGrantTtl must be positive");
        }
        if (readGrantMaxTtl == null || readGrantMaxTtl.isNegative() || readGrantMaxTtl.isZero()) {
            throw new IllegalArgumentException("readGrantMaxTtl must be positive");
        }
    }

    /**
     * 按本约束为给定文件大小计算分片布局：优先使用建议分片大小，
     * 分片数超过 {@link #maxParts} 时自动放大到整 MiB。
     */
    public PartLayout planParts(long byteSize) {
        if (byteSize <= 0 || byteSize > maxObjectSize) {
            throw new IllegalArgumentException("byteSize out of provider bounds: " + byteSize);
        }
        long partSize = recommendedPartSize;
        long ceilDiv = Math.ceilDiv(byteSize, (long) maxParts);
        if (ceilDiv > partSize) {
            long mib = 1024L * 1024;
            long multiples = Math.ceilDiv(ceilDiv, mib);
            long rounded = multiples > Long.MAX_VALUE / mib ? ceilDiv : multiples * mib;
            partSize = rounded <= maxPartSize ? rounded : ceilDiv;
        }
        partSize = Math.min(Math.max(partSize, minPartSize), maxPartSize);
        long plannedParts = Math.ceilDiv(byteSize, partSize);
        if (plannedParts > maxParts) {
            throw new IllegalStateException("provider constraints cannot represent object size " + byteSize);
        }
        int totalParts = Math.toIntExact(plannedParts);
        return new PartLayout(partSize, totalParts);
    }

    /** 分片布局：除最后一片外每片 {@code partSize} 字节。 */
    public record PartLayout(long partSize, int totalParts) {

        public PartLayout {
            if (partSize <= 0 || totalParts <= 0) {
                throw new IllegalArgumentException("part layout must be positive");
            }
        }

        /** 第 partNumber 片（从 1 开始）的期望字节数。 */
        public long expectedPartLength(long byteSize, int partNumber) {
            if (byteSize <= 0 || Math.ceilDiv(byteSize, partSize) != totalParts) {
                throw new IllegalStateException("invalid part layout for size " + byteSize);
            }
            if (partNumber < 1 || partNumber > totalParts) {
                throw new IllegalArgumentException("partNumber out of range: " + partNumber);
            }
            if (partNumber < totalParts) return partSize;
            long remainder = byteSize - partSize * (totalParts - 1);
            if (remainder <= 0) throw new IllegalStateException("invalid part layout for size " + byteSize);
            return remainder;
        }
    }
}
