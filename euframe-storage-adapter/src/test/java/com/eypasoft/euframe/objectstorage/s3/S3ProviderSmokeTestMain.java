package com.eypasoft.euframe.objectstorage.s3;

import com.eypasoft.euframe.objectstorage.InitiateUploadCommand;
import com.eypasoft.euframe.objectstorage.StorageObjectRef;
import com.eypasoft.euframe.objectstorage.UploadContext;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.time.Duration;
import java.util.Arrays;
import java.util.UUID;

/**
 * 真实 S3 兼容存储冒烟工具。仅在命令行显式传入环境变量时运行，
 * 使用随机 test key，并在 finally 中 abort/delete，避免污染桶。
 *
 * <p>用法见 infrastructure/object-storage/README.md。</p>
 */
public final class S3ProviderSmokeTestMain {

    private S3ProviderSmokeTestMain() {
    }

    public static void main(String[] args) {
        String endpoint = required("APP_CONTENT_S3_ENDPOINT");
        String region = env("APP_CONTENT_S3_REGION", "auto");
        String bucket = required("APP_CONTENT_S3_BUCKET");
        String accessKey = required("APP_CONTENT_S3_ACCESS_KEY_ID");
        String secret = required("APP_CONTENT_S3_SECRET_ACCESS_KEY");
        byte[] bytes = new byte[11 * 1024 * 1024 + 37];
        for (int i = 0; i < bytes.length; i++) bytes[i] = (byte) (i % 251);
        String key = "euframe-smoke/" + UUID.randomUUID() + ".bin";

        try (S3CompatibleStorageProvider provider = new S3CompatibleStorageProvider("s3", new S3StorageProperties(
                URI.create(endpoint), region, bucket, accessKey, secret,
                Duration.ofMinutes(15), Duration.ofHours(1)))) {
            var initiated = provider.initiateUpload(new InitiateUploadCommand(
                    key, bytes.length, "application/octet-stream", "smoke.bin"));
            UploadContext upload = new UploadContext(
                    key, initiated.providerUploadId(), bytes.length, "application/octet-stream",
                    initiated.layout().partSize(), initiated.layout().totalParts());
            try {
                int offset = 0;
                for (int part = 1; part <= upload.totalParts(); part++) {
                    int length = Math.toIntExact(upload.expectedPartLength(part));
                    provider.uploadProxyPart(upload, part, length,
                            new ByteArrayInputStream(Arrays.copyOfRange(bytes, offset, offset + length)));
                    offset += length;
                }
                var listed = provider.listParts(upload);
                if (listed.size() != upload.totalParts()) {
                    throw new IllegalStateException("ListParts count mismatch");
                }
                var completed = provider.completeUpload(upload);
                if (completed.byteSize() != bytes.length) throw new IllegalStateException("complete size mismatch");
                var stat = provider.headObject(StorageObjectRef.ofKey(key)).orElseThrow();
                if (stat.byteSize() != bytes.length) throw new IllegalStateException("head size mismatch");
                try (var input = provider.openObjectForInspection(StorageObjectRef.ofKey(key))) {
                    if (!Arrays.equals(bytes, input.readAllBytes())) throw new IllegalStateException("content mismatch");
                } catch (java.io.IOException e) {
                    throw new IllegalStateException("read failed", e);
                }
                // complete 重放必须返回同一对象
                if (provider.completeUpload(upload).byteSize() != bytes.length) {
                    throw new IllegalStateException("idempotent complete failed");
                }
                System.out.println("R2_SMOKE_OK key=" + key + " parts=" + listed.size() + " bytes=" + bytes.length);
            } finally {
                try {
                    provider.abortUpload(upload);
                } catch (RuntimeException ignored) {
                }
                provider.deleteObject(StorageObjectRef.ofKey(key));
            }
        }
    }

    private static String required(String key) {
        String value = System.getenv(key);
        if (value == null || value.isBlank()) throw new IllegalStateException("missing environment variable: " + key);
        return value;
    }

    private static String env(String key, String fallback) {
        String value = System.getenv(key);
        return value == null || value.isBlank() ? fallback : value;
    }
}
