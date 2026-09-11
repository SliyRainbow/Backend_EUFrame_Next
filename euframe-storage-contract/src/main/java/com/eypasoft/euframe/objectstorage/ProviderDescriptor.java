package com.eypasoft.euframe.objectstorage;

import java.util.Set;

/**
 * provider 自描述：身份 + 策略 + 能力 + 约束。上层据此协商行为，
 * 不允许出现基于 providerId 字符串的厂商分支。
 *
 * @param providerId   稳定标识（如 "s3"、"local"、"123pan"），落库到会话与资产行
 * @param bucketName   逻辑桶名（本地磁盘等无桶概念的实现可返回固定值）
 * @param strategy     上传策略
 * @param capabilities 能力集合
 * @param constraints  硬性约束
 */
public record ProviderDescriptor(
        String providerId,
        String bucketName,
        UploadStrategy strategy,
        Set<StorageCapability> capabilities,
        StorageConstraints constraints
) {
    public ProviderDescriptor {
        if (providerId == null || providerId.isBlank()) {
            throw new IllegalArgumentException("providerId must not be blank");
        }
        if (bucketName == null) bucketName = "";
        if (strategy == null) throw new IllegalArgumentException("strategy must not be null");
        capabilities = capabilities == null ? Set.of() : Set.copyOf(capabilities);
        if (constraints == null) throw new IllegalArgumentException("constraints must not be null");
        if (strategy == UploadStrategy.DIRECT_MULTIPART
                && !capabilities.contains(StorageCapability.BROWSER_DIRECT_UPLOAD)) {
            throw new IllegalArgumentException("DIRECT_MULTIPART provider must declare BROWSER_DIRECT_UPLOAD");
        }
    }

    public boolean supports(StorageCapability capability) {
        return capabilities.contains(capability);
    }
}
