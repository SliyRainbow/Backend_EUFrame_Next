package com.eypasoft.euframe.objectstorage.s3;

import java.net.URI;
import java.time.Duration;

/**
 * S3 兼容存储的连接配置。适用于 Cloudflare R2、AWS S3、MinIO、
 * 阿里云 OSS（S3 端点）、腾讯云 COS（S3 端点）等——接入新厂商只需
 * 提供不同的 endpoint/region/bucket/凭据，零代码改动。
 *
 * <p>凭据由装配层从环境变量注入，绝不落数据库、不进日志。</p>
 *
 * @param endpoint        S3 API 端点（R2 为 https://{accountId}.r2.cloudflarestorage.com）
 * @param region          区域（R2 固定为 "auto"）
 * @param bucket          桶名
 * @param accessKeyId     访问密钥 ID
 * @param secretAccessKey 访问密钥
 * @param uploadGrantTtl  分片上传预签名有效期
 * @param readGrantMaxTtl 读取预签名最长有效期
 */
public record S3StorageProperties(
        URI endpoint,
        String region,
        String bucket,
        String accessKeyId,
        String secretAccessKey,
        Duration uploadGrantTtl,
        Duration readGrantMaxTtl
) {
    public S3StorageProperties {
        if (endpoint == null || !"https".equalsIgnoreCase(endpoint.getScheme())
                && !isLoopback(endpoint)) {
            throw new IllegalArgumentException("S3 endpoint must be HTTPS (or loopback for tests)");
        }
        if (region == null || region.isBlank()) throw new IllegalArgumentException("region must not be blank");
        if (bucket == null || bucket.isBlank()) throw new IllegalArgumentException("bucket must not be blank");
        if (accessKeyId == null || accessKeyId.isBlank()) {
            throw new IllegalArgumentException("accessKeyId must not be blank");
        }
        if (secretAccessKey == null || secretAccessKey.isBlank()) {
            throw new IllegalArgumentException("secretAccessKey must not be blank");
        }
        if (uploadGrantTtl == null || uploadGrantTtl.isNegative() || uploadGrantTtl.isZero()) {
            uploadGrantTtl = Duration.ofMinutes(15);
        }
        if (readGrantMaxTtl == null || readGrantMaxTtl.isNegative() || readGrantMaxTtl.isZero()) {
            readGrantMaxTtl = Duration.ofHours(1);
        }
    }

    private static boolean isLoopback(URI endpoint) {
        String host = endpoint.getHost();
        return host != null && (host.equals("localhost") || host.equals("127.0.0.1"));
    }

    /** toString 不输出凭据，防止意外进日志。 */
    @Override
    public String toString() {
        return "S3StorageProperties[endpoint=" + endpoint + ", region=" + region + ", bucket=" + bucket + "]";
    }
}
