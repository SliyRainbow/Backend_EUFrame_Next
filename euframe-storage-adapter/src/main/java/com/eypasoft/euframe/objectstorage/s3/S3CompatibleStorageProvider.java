package com.eypasoft.euframe.objectstorage.s3;

import com.eypasoft.euframe.objectstorage.CompletedObject;
import com.eypasoft.euframe.objectstorage.InitiateUploadCommand;
import com.eypasoft.euframe.objectstorage.InitiatedUpload;
import com.eypasoft.euframe.objectstorage.ObjectStat;
import com.eypasoft.euframe.objectstorage.ObjectReadRange;
import com.eypasoft.euframe.objectstorage.ObjectStorageException;
import com.eypasoft.euframe.objectstorage.ObjectStorageProvider;
import com.eypasoft.euframe.objectstorage.PartUploadGrant;
import com.eypasoft.euframe.objectstorage.ProviderDescriptor;
import com.eypasoft.euframe.objectstorage.ReadGrant;
import com.eypasoft.euframe.objectstorage.ReadGrantCommand;
import com.eypasoft.euframe.objectstorage.StorageCapability;
import com.eypasoft.euframe.objectstorage.StorageConstraints;
import com.eypasoft.euframe.objectstorage.StorageObjectRef;
import com.eypasoft.euframe.objectstorage.StoredPart;
import com.eypasoft.euframe.objectstorage.UploadContext;
import com.eypasoft.euframe.objectstorage.internal.PartVerification;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.awscore.exception.AwsServiceException;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.AbortMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.CompleteMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.CompletedMultipartUpload;
import software.amazon.awssdk.services.s3.model.CompletedPart;
import software.amazon.awssdk.services.s3.model.CreateMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.ListPartsRequest;
import software.amazon.awssdk.services.s3.model.ListPartsResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.NoSuchUploadException;
import software.amazon.awssdk.services.s3.model.UploadPartRequest;
import software.amazon.awssdk.services.s3.model.UploadPartResponse;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedUploadPartRequest;
import software.amazon.awssdk.services.s3.presigner.model.UploadPartPresignRequest;

import java.io.IOException;
import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * S3 兼容对象存储 provider（Cloudflare R2 / AWS S3 / MinIO / OSS / COS…）。
 *
 * <p>安全设计（来自 R2 试验程序验证过的方案）：</p>
 * <ul>
 *   <li>分片预签名把 Content-Length 纳入签名，实际 PUT 大小与申报不一致
 *       会被存储服务直接拒签，防止绕过配额；</li>
 *   <li>completeUpload 前用 ListParts 全量核对分片编号、单片大小与总大小，
 *       不信任客户端提交的任何 ETag 列表；</li>
 *   <li>complete/abort 幂等：上传上下文已不存在但对象已存在且大小一致时
 *       视为已完成。</li>
 * </ul>
 */
public class S3CompatibleStorageProvider implements ObjectStorageProvider, AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(S3CompatibleStorageProvider.class);

    /** S3 multipart 规格：最小分片 5MiB（最后一片除外）、最多 10000 片、单对象上限收敛到 5TiB。 */
    private static final long MIN_PART_SIZE = 5L * 1024 * 1024;
    private static final long MAX_PART_SIZE = 5L * 1024 * 1024 * 1024;
    private static final long RECOMMENDED_PART_SIZE = 10L * 1024 * 1024;
    private static final int MAX_PARTS = 10_000;
    private static final long MAX_OBJECT_SIZE = 5L * 1024 * 1024 * 1024 * 1024;

    private final String locationCode;
    private final S3StorageProperties properties;
    private final S3Client client;
    private final S3Presigner presigner;
    private final ProviderDescriptor descriptor;

    public S3CompatibleStorageProvider(String locationCode, S3StorageProperties properties) {
        this(locationCode, properties, createClient(properties), createPresigner(properties));
    }

    S3CompatibleStorageProvider(
            String locationCode,
            S3StorageProperties properties,
            S3Client client,
            S3Presigner presigner
    ) {
        this.locationCode = locationCode;
        this.properties = properties;
        this.client = client;
        this.presigner = presigner;
        this.descriptor = new ProviderDescriptor(
                locationCode,
                properties.bucket(),
                com.eypasoft.euframe.objectstorage.UploadStrategy.DIRECT_MULTIPART,
                Set.of(
                        StorageCapability.BROWSER_DIRECT_UPLOAD,
                        StorageCapability.LIST_PARTS,
                        StorageCapability.ABORT_UPLOAD,
                        StorageCapability.HEAD_OBJECT,
                        StorageCapability.RANGE_READ,
                        StorageCapability.TEMPORARY_READ_URL,
                        StorageCapability.DELETE_OBJECT
                ),
                new StorageConstraints(
                        MAX_OBJECT_SIZE, MIN_PART_SIZE, MAX_PART_SIZE, RECOMMENDED_PART_SIZE, MAX_PARTS,
                        properties.uploadGrantTtl(), properties.readGrantMaxTtl()
                )
        );
    }

    private static S3Client createClient(S3StorageProperties properties) {
        StaticCredentialsProvider credentials = credentials(properties);
        return S3Client.builder()
                .httpClientBuilder(UrlConnectionHttpClient.builder()
                        .connectionTimeout(Duration.ofSeconds(5)).socketTimeout(Duration.ofSeconds(30)))
                .overrideConfiguration(config -> config.apiCallAttemptTimeout(Duration.ofSeconds(45))
                        .apiCallTimeout(Duration.ofSeconds(120)))
                .endpointOverride(properties.endpoint())
                .region(Region.of(properties.region()))
                .credentialsProvider(credentials)
                .serviceConfiguration(pathStyleConfiguration())
                .build();
    }

    private static S3Presigner createPresigner(S3StorageProperties properties) {
        return S3Presigner.builder()
                .endpointOverride(properties.endpoint())
                .region(Region.of(properties.region()))
                .credentialsProvider(credentials(properties))
                .serviceConfiguration(pathStyleConfiguration())
                .build();
    }

    private static StaticCredentialsProvider credentials(S3StorageProperties properties) {
        return StaticCredentialsProvider.create(
                AwsBasicCredentials.create(properties.accessKeyId(), properties.secretAccessKey()));
    }

    private static S3Configuration pathStyleConfiguration() {
        return S3Configuration.builder().pathStyleAccessEnabled(true).build();
    }

    @Override
    public ProviderDescriptor describe() {
        return descriptor;
    }

    @Override
    public void validateConnection() {
        try {
            client.headBucket(builder -> builder.bucket(properties.bucket()));
        } catch (SdkException exception) {
            throw translate("validateConnection", exception);
        }
    }

    @Override
    public InitiatedUpload initiateUpload(InitiateUploadCommand command) {
        StorageConstraints.PartLayout layout = descriptor.constraints().planParts(command.byteSize());
        try {
            CreateMultipartUploadRequest.Builder request = CreateMultipartUploadRequest.builder()
                    .bucket(properties.bucket())
                    .key(command.storageKey())
                    .contentType(command.contentType());
            if (!command.originalFilename().isEmpty()) {
                // 元数据值必须 ASCII 安全，原始文件名统一 URL 编码存放
                request.metadata(Map.of("originalname",
                        URLEncoder.encode(command.originalFilename(), StandardCharsets.UTF_8)));
            }
            String uploadId = client.createMultipartUpload(request.build()).uploadId();
            return new InitiatedUpload(uploadId, layout);
        } catch (SdkException e) {
            throw translate("initiateUpload", e);
        }
    }

    @Override
    public PartUploadGrant authorizePart(UploadContext upload, int partNumber, long contentLength) {
        long expected = upload.expectedPartLength(partNumber);
        if (contentLength != expected) {
            throw new ObjectStorageException(ObjectStorageException.ErrorKind.PARTS_INCONSISTENT,
                    "part " + partNumber + " length " + contentLength + " does not match layout " + expected);
        }
        UploadPartRequest partRequest = UploadPartRequest.builder()
                .bucket(properties.bucket())
                .key(upload.storageKey())
                .uploadId(upload.providerUploadId())
                .partNumber(partNumber)
                // Explicit override avoids losing the header in presigning transformations.
                .overrideConfiguration(configuration ->
                        configuration.putHeader("Content-Length", Long.toString(contentLength)))
                .build();
        try {
            PresignedUploadPartRequest presigned = presigner.presignUploadPart(
                    UploadPartPresignRequest.builder()
                            .signatureDuration(properties.uploadGrantTtl())
                            .uploadPartRequest(partRequest)
                            .build());
            List<String> signedLengths = presigned.signedHeaders().get("content-length");
            if (signedLengths == null || !signedLengths.equals(List.of(Long.toString(contentLength)))) {
                throw new ObjectStorageException(ObjectStorageException.ErrorKind.INTERNAL,
                        "S3 presigner did not bind the expected Content-Length");
            }
            Map<String, String> headers = new LinkedHashMap<>();
            presigned.signedHeaders().forEach((name, values) -> {
                if (!name.equalsIgnoreCase("host") && !values.isEmpty()) {
                    headers.put(name, String.join(",", values));
                }
            });
            return new PartUploadGrant(
                    presigned.url().toString(), "PUT", headers, contentLength, presigned.expiration());
        } catch (SdkException e) {
            throw translate("authorizePart", e);
        }
    }

    @Override
    public StoredPart uploadProxyPart(UploadContext upload, int partNumber, long contentLength, InputStream content) {
        long expected = upload.expectedPartLength(partNumber);
        if (contentLength != expected) {
            throw new ObjectStorageException(ObjectStorageException.ErrorKind.PARTS_INCONSISTENT,
                    "part " + partNumber + " length " + contentLength + " does not match layout " + expected);
        }
        try {
            UploadPartResponse response = client.uploadPart(UploadPartRequest.builder()
                            .bucket(properties.bucket())
                            .key(upload.storageKey())
                            .uploadId(upload.providerUploadId())
                            .partNumber(partNumber)
                            .contentLength(contentLength)
                            .build(),
                    RequestBody.fromInputStream(content, contentLength));
            return new StoredPart(partNumber, contentLength, response.eTag(), Instant.now());
        } catch (SdkException e) {
            throw translate("uploadProxyPart", e);
        }
    }

    @Override
    public List<StoredPart> listParts(UploadContext upload) {
        List<StoredPart> parts = new ArrayList<>();
        Integer marker = null;
        try {
            do {
                ListPartsResponse response = client.listParts(ListPartsRequest.builder()
                        .bucket(properties.bucket())
                        .key(upload.storageKey())
                        .uploadId(upload.providerUploadId())
                        .partNumberMarker(marker)
                        .build());
                response.parts().forEach(part -> parts.add(new StoredPart(
                        part.partNumber(), part.size(), part.eTag(),
                        part.lastModified())));
                if (Boolean.TRUE.equals(response.isTruncated())) {
                    Integer nextMarker = response.nextPartNumberMarker();
                    if (nextMarker == null || nextMarker <= (marker == null ? 0 : marker)) {
                        throw new ObjectStorageException(ObjectStorageException.ErrorKind.INTERNAL,
                                "S3 ListParts returned a non-advancing pagination marker");
                    }
                    marker = nextMarker;
                } else {
                    marker = null;
                }
            } while (marker != null);
        } catch (NoSuchUploadException e) {
            throw uploadNotFound(e);
        } catch (AwsServiceException e) {
            if (isNoSuchUpload(e)) throw uploadNotFound(e);
            throw translate("listParts", e);
        } catch (SdkException e) {
            throw translate("listParts", e);
        }
        parts.sort(Comparator.comparingInt(StoredPart::partNumber));
        return parts;
    }

    @Override
    public CompletedObject completeUpload(UploadContext upload) {
        List<StoredPart> parts;
        try {
            parts = listParts(upload);
        } catch (ObjectStorageException e) {
            if (e.kind() == ObjectStorageException.ErrorKind.UPLOAD_NOT_FOUND) {
                // 幂等：上传上下文已不存在——若对象已存在且大小一致，视为已完成
                return completedObjectIfPresent(upload).orElseThrow(() -> e);
            }
            throw e;
        }
        PartVerification.verify(upload, parts);
        try {
            CompletedMultipartUpload completed = CompletedMultipartUpload.builder()
                    .parts(parts.stream()
                            .map(p -> CompletedPart.builder().partNumber(p.partNumber()).eTag(p.etag()).build())
                            .toList())
                    .build();
            String etag = client.completeMultipartUpload(CompleteMultipartUploadRequest.builder()
                    .bucket(properties.bucket())
                    .key(upload.storageKey())
                    .uploadId(upload.providerUploadId())
                    .multipartUpload(completed)
                    .build()).eTag();
            return new CompletedObject(StorageObjectRef.ofKey(upload.storageKey()), upload.byteSize(), etag);
        } catch (NoSuchUploadException e) {
            return completedObjectIfPresent(upload).orElseThrow(() -> uploadNotFound(e));
        } catch (AwsServiceException e) {
            if (isNoSuchUpload(e)) {
                return completedObjectIfPresent(upload).orElseThrow(() -> uploadNotFound(e));
            }
            throw translate("completeUpload", e);
        } catch (SdkException e) {
            throw translate("completeUpload", e);
        }
    }

    private Optional<CompletedObject> completedObjectIfPresent(UploadContext upload) {
        return headObject(StorageObjectRef.ofKey(upload.storageKey()))
                .filter(stat -> stat.byteSize() == upload.byteSize())
                .map(stat -> new CompletedObject(
                        StorageObjectRef.ofKey(upload.storageKey()), stat.byteSize(), stat.etag()));
    }

    @Override
    public void abortUpload(UploadContext upload) {
        try {
            client.abortMultipartUpload(AbortMultipartUploadRequest.builder()
                    .bucket(properties.bucket())
                    .key(upload.storageKey())
                    .uploadId(upload.providerUploadId())
                    .build());
        } catch (NoSuchUploadException e) {
            log.debug("abortUpload: upload {} already gone", upload.providerUploadId());
        } catch (AwsServiceException e) {
            if (isNoSuchUpload(e)) {
                log.debug("abortUpload: upload {} already gone", upload.providerUploadId());
                return;
            }
            throw translate("abortUpload", e);
        } catch (SdkException e) {
            throw translate("abortUpload", e);
        }
    }

    @Override
    public void cleanupUninitializedUpload(InitiateUploadCommand command) {
        // CreateMultipartUpload has no idempotency token. A lost response can leave
        // several upload IDs for this unique key; enumerate and abort each exact match.
        try {
            var response = client.listMultipartUploads(software.amazon.awssdk.services.s3.model.ListMultipartUploadsRequest.builder()
                    .bucket(properties.bucket()).prefix(command.storageKey()).maxUploads(100).build());
            for (var remote : response.uploads()) {
                if (!command.storageKey().equals(remote.key())) continue;
                try {
                    client.abortMultipartUpload(AbortMultipartUploadRequest.builder()
                            .bucket(properties.bucket()).key(remote.key()).uploadId(remote.uploadId()).build());
                } catch (AwsServiceException failure) {
                    if (!isNoSuchUpload(failure)) throw failure;
                }
            }
            if (Boolean.TRUE.equals(response.isTruncated())) {
                throw new ObjectStorageException(ObjectStorageException.ErrorKind.TRANSIENT,
                        "multipart initialization cleanup requires another batch");
            }
            deleteObject(StorageObjectRef.ofKey(command.storageKey()));
        } catch (SdkException failure) {
            throw translate("cleanupUninitializedUpload", failure);
        }
    }

    @Override
    public Optional<ObjectStat> headObject(StorageObjectRef object) {
        try {
            HeadObjectResponse response = client.headObject(HeadObjectRequest.builder()
                    .bucket(properties.bucket())
                    .key(object.storageKey())
                    .build());
            return Optional.of(new ObjectStat(
                    response.contentLength(), response.contentType(), response.eTag(), response.lastModified()));
        } catch (NoSuchKeyException e) {
            return Optional.empty();
        } catch (AwsServiceException e) {
            if (e.statusCode() == 404) return Optional.empty();
            throw translate("headObject", e);
        } catch (SdkException e) {
            throw translate("headObject", e);
        }
    }

    @Override
    public Optional<byte[]> readObjectPrefix(StorageObjectRef object, ObjectStat expected, int maxBytes) {
        if (maxBytes < 1 || maxBytes > 4 * 1024 * 1024) {
            throw new IllegalArgumentException("Object inspection prefix must be between 1 byte and 4 MiB");
        }
        if (expected.byteSize() == 0) return Optional.of(new byte[0]);
        if (expected.etag() == null || expected.etag().isBlank()) {
            throw new ObjectStorageException(ObjectStorageException.ErrorKind.TRANSIENT,
                    "object version is unavailable for bounded inspection");
        }
        int length = Math.toIntExact(Math.min(expected.byteSize(), maxBytes));
        String range = "bytes=0-" + (length - 1);
        String contentRange = "bytes 0-" + (length - 1) + "/" + expected.byteSize();
        try (ResponseInputStream<GetObjectResponse> input = client.getObject(GetObjectRequest.builder()
                .bucket(properties.bucket()).key(object.storageKey()).range(range)
                .ifMatch(expected.etag()).build())) {
            try {
                GetObjectResponse response = input.response();
                if (response.sdkHttpResponse().statusCode() != 206
                        || !Objects.equals(response.contentLength(), (long) length)
                        || !contentRange.equals(response.contentRange())
                        || !Objects.equals(expected.etag(), response.eTag())) {
                    throw new ObjectStorageException(ObjectStorageException.ErrorKind.TRANSIENT,
                            "object storage did not return the requested immutable prefix");
                }
                byte[] prefix = input.readNBytes(length);
                if (prefix.length != length) throw new IOException("Object inspection prefix is truncated");
                return Optional.of(prefix);
            } catch (RuntimeException | IOException exception) {
                input.abort();
                throw exception;
            }
        } catch (NoSuchKeyException exception) {
            throw new ObjectStorageException(ObjectStorageException.ErrorKind.OBJECT_NOT_FOUND,
                    "object not found: bounded inspection", exception);
        } catch (SdkException exception) {
            throw translate("readObjectPrefix", exception);
        } catch (IOException exception) {
            throw new ObjectStorageException(ObjectStorageException.ErrorKind.TRANSIENT,
                    "object prefix could not be read", exception);
        }
    }

    @Override
    public InputStream openObjectForInspection(StorageObjectRef object) {
        try {
            return abortOnClose(client.getObject(GetObjectRequest.builder()
                    .bucket(properties.bucket())
                    .key(object.storageKey())
                    .build()));
        } catch (NoSuchKeyException e) {
            throw new ObjectStorageException(ObjectStorageException.ErrorKind.OBJECT_NOT_FOUND,
                    "object not found: inspection", e);
        } catch (SdkException e) {
            throw translate("openObjectForInspection", e);
        }
    }

    @Override
    public ReadGrant createReadGrant(ReadGrantCommand command) {
        Duration ttl = command.ttl().compareTo(properties.readGrantMaxTtl()) > 0
                ? properties.readGrantMaxTtl() : command.ttl();
        GetObjectRequest.Builder request = GetObjectRequest.builder()
                .bucket(properties.bucket())
                .key(command.object().storageKey());
        if (command.disposition() == ReadGrantCommand.Disposition.ATTACHMENT) {
            request.responseContentDisposition(contentDisposition(command.filename()));
        }
        try {
            PresignedGetObjectRequest presigned = presigner.presignGetObject(GetObjectPresignRequest.builder()
                    .signatureDuration(ttl)
                    .getObjectRequest(request.build())
                    .build());
            return new ReadGrant(presigned.url().toString(), presigned.expiration());
        } catch (SdkException e) {
            throw translate("createReadGrant", e);
        }
    }

    @Override
    public InputStream openObjectRange(StorageObjectRef object, ObjectReadRange range) {
        try {
            GetObjectRequest.Builder request = GetObjectRequest.builder().bucket(properties.bucket())
                    .key(object.storageKey()).range(range.requestHeader());
            String etag = range.expected().etag();
            if (etag != null && !etag.isBlank()) request.ifMatch(etag);
            ResponseInputStream<GetObjectResponse> input = client.getObject(request.build());
            GetObjectResponse response = input.response();
            if (response.sdkHttpResponse().statusCode() != 206
                    || !Objects.equals(response.contentLength(), range.length())
                    || !range.responseHeader().equals(response.contentRange())
                    || (etag != null && !etag.isBlank() && !etag.equals(response.eTag()))) {
                input.abort();
                throw new ObjectStorageException(ObjectStorageException.ErrorKind.TRANSIENT,
                        "object storage did not return the requested range");
            }
            return abortOnClose(input);
        } catch (SdkException failure) {
            throw translate("openObjectRange", failure);
        }
    }

    /** AWS HTTP streams may drain unread bytes on close; cancellation must stop network I/O. */
    private static InputStream abortOnClose(ResponseInputStream<GetObjectResponse> input) {
        return new java.io.FilterInputStream(input) {
            private long remaining = input.response().contentLength() == null ? -1 : input.response().contentLength();

            @Override
            public int read() throws IOException {
                int value = input.read();
                if (value >= 0 && remaining > 0) remaining--;
                return value;
            }

            @Override
            public int read(byte[] bytes, int offset, int length) throws IOException {
                int count = input.read(bytes, offset, length);
                if (count > 0 && remaining >= 0) remaining -= count;
                return count;
            }

            @Override
            public long skip(long count) throws IOException {
                long skipped = input.skip(count);
                if (remaining >= 0) remaining -= skipped;
                return skipped;
            }

            @Override
            public void close() throws IOException {
                if (remaining == 0) input.close();
                else input.abort();
            }
        };
    }

    /** RFC 5987 双编码：ASCII 回退 + filename* 精确恢复原始文件名。 */
    private static String contentDisposition(String filename) {
        String safe = filename.isEmpty() ? "download" : filename;
        String ascii = safe.replaceAll("[^\\x20-\\x7E]", "_").replace("\"", "'");
        String encoded = URLEncoder.encode(safe, StandardCharsets.UTF_8).replace("+", "%20");
        return "attachment; filename=\"" + ascii + "\"; filename*=UTF-8''" + encoded;
    }

    @Override
    public void deleteObject(StorageObjectRef object) {
        try {
            client.deleteObject(DeleteObjectRequest.builder()
                    .bucket(properties.bucket())
                    .key(object.storageKey())
                    .build());
        } catch (SdkException e) {
            throw translate("deleteObject", e);
        }
    }

    private static boolean isNoSuchUpload(AwsServiceException exception) {
        if (exception.statusCode() == 404) return true;
        return exception.awsErrorDetails() != null
                && "NoSuchUpload".equals(exception.awsErrorDetails().errorCode());
    }

    private static ObjectStorageException uploadNotFound(Exception cause) {
        return new ObjectStorageException(ObjectStorageException.ErrorKind.UPLOAD_NOT_FOUND,
                "multipart upload not found", cause);
    }

    /** SDK 异常翻译为供上层决策的稳定类别；消息不含签名 URL 与凭据。 */
    private ObjectStorageException translate(String operation, SdkException e) {
        ObjectStorageException.ErrorKind kind = ObjectStorageException.ErrorKind.INTERNAL;
        if (e instanceof AwsServiceException service) {
            int status = service.statusCode();
            if (status == 404) kind = ObjectStorageException.ErrorKind.OBJECT_NOT_FOUND;
            else if (status == 401 || status == 403) kind = ObjectStorageException.ErrorKind.CONFIGURATION;
            else if (status >= 500 || status == 429) kind = ObjectStorageException.ErrorKind.TRANSIENT;
        } else if (e.retryable()) {
            kind = ObjectStorageException.ErrorKind.TRANSIENT;
        }
        return new ObjectStorageException(kind,
                "s3 location '" + locationCode + "' operation " + operation + " failed", e);
    }

    @Override
    public void close() {
        presigner.close();
        client.close();
    }
}
