package com.eypasoft.euframe.objectstorage;

/**
 * 一次进行中上传的完整上下文，来自数据库中的上传会话行。
 * provider 的所有分片/完成/放弃操作都以它为输入，保证 provider 无状态。
 *
 * @param storageKey       对象 key
 * @param providerUploadId provider 侧上传上下文 ID
 * @param byteSize         申报总字节数
 * @param contentType      申报 MIME
 * @param partSize         分片大小（最后一片可小于该值）
 * @param totalParts       分片总数
 */
public record UploadContext(
        String storageKey,
        String providerUploadId,
        long byteSize,
        String contentType,
        long partSize,
        int totalParts
) {
    public UploadContext {
        if (storageKey == null || storageKey.isBlank()) {
            throw new IllegalArgumentException("storageKey must not be blank");
        }
        if (providerUploadId == null || providerUploadId.isBlank()) {
            throw new IllegalArgumentException("providerUploadId must not be blank");
        }
        if (byteSize <= 0) throw new IllegalArgumentException("byteSize must be positive");
        if (partSize <= 0 || totalParts <= 0) {
            throw new IllegalArgumentException("part layout must be positive");
        }
        if (Math.ceilDiv(byteSize, partSize) != totalParts) {
            throw new IllegalArgumentException("part layout does not match byteSize");
        }
    }

    public StorageConstraints.PartLayout layout() {
        return new StorageConstraints.PartLayout(partSize, totalParts);
    }

    /** 第 partNumber 片（从 1 开始）的期望字节数。 */
    public long expectedPartLength(int partNumber) {
        return layout().expectedPartLength(byteSize, partNumber);
    }
}
