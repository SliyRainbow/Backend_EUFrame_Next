package com.eypasoft.euframe.objectstorage;

/**
 * 发起上传的结果。
 *
 * @param providerUploadId provider 侧上传上下文 ID（S3 uploadId、123 云盘 preuploadID 等）
 * @param layout           服务端确定的分片布局
 */
public record InitiatedUpload(
        String providerUploadId,
        StorageConstraints.PartLayout layout
) {
    public InitiatedUpload {
        if (providerUploadId == null || providerUploadId.isBlank()) {
            throw new IllegalArgumentException("providerUploadId must not be blank");
        }
        if (layout == null) throw new IllegalArgumentException("layout must not be null");
    }
}
