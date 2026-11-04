package com.eypasoft.euframe.objectstorage.s3;

import com.eypasoft.euframe.objectstorage.DeliveryMode;
import com.eypasoft.euframe.objectstorage.ObjectStorageProvider;
import com.eypasoft.euframe.objectstorage.ObjectStorageProviderFactory;
import com.eypasoft.euframe.objectstorage.StorageAdapterDescriptor;
import com.eypasoft.euframe.objectstorage.StorageAdapterDescriptor.ConfigurationField;
import com.eypasoft.euframe.objectstorage.StorageAdapterDescriptor.FieldType;
import com.eypasoft.euframe.objectstorage.StorageLocationDefinition;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Set;

/** Built-in plugin for S3-compatible vendors, including Cloudflare R2. */
public final class S3StorageProviderFactory implements ObjectStorageProviderFactory {

    @Override
    public StorageAdapterDescriptor descriptor() {
        return new StorageAdapterDescriptor("s3", "S3 兼容对象存储",
                "适用于 Cloudflare R2、AWS S3、MinIO 以及兼容 S3 API 的 OSS/COS。",
                List.of(
                        new ConfigurationField("endpoint", "Endpoint", FieldType.URL, true, false, true, "",
                                "R2 示例：https://<account>.r2.cloudflarestorage.com"),
                        new ConfigurationField("region", "Region", FieldType.TEXT, true, false, true, "auto",
                                "Cloudflare R2 使用 auto"),
                        new ConfigurationField("bucket", "Bucket", FieldType.TEXT, true, false, true, "", "对象桶名称"),
                        new ConfigurationField("accessKeyId", "Access Key ID", FieldType.PASSWORD, true, true, false, "",
                                "仅加密保存，不会回传"),
                        new ConfigurationField("secretAccessKey", "Secret Access Key", FieldType.PASSWORD, true, true, false,
                                "", "仅加密保存，不会回传")),
                List.of(DeliveryMode.PROVIDER_PRESIGN, DeliveryMode.WORKER_GATEWAY, DeliveryMode.APPLICATION_STREAM));
    }

    @Override
    public ObjectStorageProvider create(StorageLocationDefinition location) {
        return new S3CompatibleStorageProvider(location.locationCode(), new S3StorageProperties(
                URI.create(required(location, "endpoint")), value(location, "region", "auto"),
                required(location, "bucket"), secret(location, "accessKeyId"),
                secret(location, "secretAccessKey"), Duration.ofMinutes(15), Duration.ofHours(1)));
    }

    /** Presigned URLs are path-style ({@code endpoint/bucket/key}): direct part uploads and presigned reads both go to the endpoint. */
    @Override
    public Set<URI> browserEndpoints(StorageLocationDefinition location) {
        return Set.of(URI.create(required(location, "endpoint")));
    }

    private static String required(StorageLocationDefinition l, String key) {
        String value = l.settings().get(key);
        if (value == null || value.isBlank()) throw new IllegalArgumentException("missing S3 setting: " + key);
        return value.trim();
    }
    private static String value(StorageLocationDefinition l, String key, String fallback) {
        String value = l.settings().get(key);
        return value == null || value.isBlank() ? fallback : value.trim();
    }
    private static String secret(StorageLocationDefinition l, String key) {
        String value = l.secrets().get(key);
        if (value == null || value.isBlank()) throw new IllegalArgumentException("missing S3 credential: " + key);
        return value;
    }
}
