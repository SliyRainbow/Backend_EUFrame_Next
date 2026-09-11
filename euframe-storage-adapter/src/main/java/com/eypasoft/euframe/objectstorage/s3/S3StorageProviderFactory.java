package com.eypasoft.euframe.objectstorage.s3;

import com.eypasoft.euframe.objectstorage.ObjectStorageProvider;
import com.eypasoft.euframe.objectstorage.ObjectStorageProviderFactory;
import com.eypasoft.euframe.objectstorage.StorageAdapterDescriptor;
import com.eypasoft.euframe.objectstorage.StorageLocationDefinition;

import java.net.URI;
import java.time.Duration;
import java.util.List;

/** Built-in plugin for S3-compatible vendors, including Cloudflare R2. */
public final class S3StorageProviderFactory implements ObjectStorageProviderFactory {
    @Override
    public StorageAdapterDescriptor descriptor() {
        return new StorageAdapterDescriptor("s3", "S3 兼容对象存储",
                "适用于 Cloudflare R2、AWS S3、MinIO 以及兼容 S3 API 的 OSS/COS。",
                List.of(
                        new StorageAdapterDescriptor.ConfigurationField("endpoint", "Endpoint", StorageAdapterDescriptor.FieldType.URL, true, false, true, "", "R2 示例：https://<account>.r2.cloudflarestorage.com"),
                        new StorageAdapterDescriptor.ConfigurationField("region", "Region", StorageAdapterDescriptor.FieldType.TEXT, true, false, true, "auto", "Cloudflare R2 使用 auto"),
                        new StorageAdapterDescriptor.ConfigurationField("bucket", "Bucket", StorageAdapterDescriptor.FieldType.TEXT, true, false, true, "", "对象桶名称"),
                        new StorageAdapterDescriptor.ConfigurationField("accessKeyId", "Access Key ID", StorageAdapterDescriptor.FieldType.PASSWORD, true, true, false, "", "仅加密保存，不会回传"),
                        new StorageAdapterDescriptor.ConfigurationField("secretAccessKey", "Secret Access Key", StorageAdapterDescriptor.FieldType.PASSWORD, true, true, false, "", "仅加密保存，不会回传"),
                        new StorageAdapterDescriptor.ConfigurationField("workerGatewayAudience", "Worker Audience", StorageAdapterDescriptor.FieldType.TEXT, false, false, false, "", "Worker 域名（含非标准端口）"),
                        new StorageAdapterDescriptor.ConfigurationField("workerGatewayKeyId", "Worker Key ID", StorageAdapterDescriptor.FieldType.TEXT, false, false, false, "v1", "签名密钥版本"),
                        new StorageAdapterDescriptor.ConfigurationField("workerGatewayTokenSecret", "Worker Token Secret", StorageAdapterDescriptor.FieldType.PASSWORD, false, true, false, "", "与 Worker Secret 相同的 Base64 随机密钥")
                ), List.of("provider-presign", "worker-gateway", "application-stream"));
    }

    @Override
    public ObjectStorageProvider create(StorageLocationDefinition location) {
        return new S3CompatibleStorageProvider(location.locationCode(), new S3StorageProperties(
                URI.create(required(location, "endpoint")), value(location, "region", "auto"),
                required(location, "bucket"), secret(location, "accessKeyId"),
                secret(location, "secretAccessKey"), Duration.ofMinutes(15), Duration.ofHours(1)));
    }

    private static String required(StorageLocationDefinition l, String key) {
        String value = l.settings().get(key);
        if (value == null || value.isBlank()) throw new IllegalArgumentException("missing S3 setting: " + key);
        return value.trim();
    }
    private static String value(StorageLocationDefinition l, String key, String fallback) {
        String value = l.settings().get(key); return value == null || value.isBlank() ? fallback : value.trim();
    }
    private static String secret(StorageLocationDefinition l, String key) {
        String value = l.secrets().get(key);
        if (value == null || value.isBlank()) throw new IllegalArgumentException("missing S3 credential: " + key);
        return value;
    }
}
