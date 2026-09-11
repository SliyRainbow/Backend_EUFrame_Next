package com.eypasoft.euframe.objectstorage;

/**
 * 发起上传的命令。
 *
 * @param storageKey       服务端生成的对象 key（provider 不得改写）
 * @param byteSize         申报的对象总字节数
 * @param contentType      申报的 MIME 类型（完成后仍会做真实 MIME 检查）
 * @param originalFilename 原始文件名，仅作为元数据保存，绝不参与 key 拼接
 */
public record InitiateUploadCommand(
        String storageKey,
        long byteSize,
        String contentType,
        String originalFilename
) {
    public InitiateUploadCommand {
        if (storageKey == null || storageKey.isBlank()) {
            throw new IllegalArgumentException("storageKey must not be blank");
        }
        if (byteSize <= 0) throw new IllegalArgumentException("byteSize must be positive");
        if (contentType == null || contentType.isBlank()) {
            throw new IllegalArgumentException("contentType must not be blank");
        }
        originalFilename = originalFilename == null ? "" : originalFilename.trim();
    }
}
