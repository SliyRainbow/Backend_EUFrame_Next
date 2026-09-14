package com.eypasoft.euframe.objectstorage.pan123;

import com.eypasoft.euframe.objectstorage.CompletedObject;
import com.eypasoft.euframe.objectstorage.InitiateUploadCommand;
import com.eypasoft.euframe.objectstorage.InitiatedUpload;
import com.eypasoft.euframe.objectstorage.ObjectStat;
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
import com.eypasoft.euframe.objectstorage.UnsupportedStorageOperationException;
import com.eypasoft.euframe.objectstorage.UploadContext;
import com.eypasoft.euframe.objectstorage.internal.PartStagingArea;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.BufferedSink;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * 123 云盘 OpenAPI V2 provider（MANAGED_MULTIPART）。
 *
 * <p>浏览器把分片 PUT 给后端（暂存在 {@link PartStagingArea}），complete 时
 * 拼接完整文件、计算 MD5 后按官方协议上传：create → slice → upload_complete。
 * 平台 access token 绝不下发浏览器。</p>
 *
 * <p>失败清理：complete 过程中一旦拿到远端 preuploadID/fileID 即写孤儿日志，
 * 由装配层定时调用 {@link #recoverOrphanedUploads()} 兜底回收。</p>
 */
public class Pan123StorageProvider implements ObjectStorageProvider {

    private static final Logger log = LoggerFactory.getLogger(Pan123StorageProvider.class);

    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
    private static final MediaType OCTET_STREAM = MediaType.get("application/octet-stream");
    private static final Duration TOKEN_REFRESH_SKEW = Duration.ofMinutes(2);
    private static final Duration ORPHAN_RECOVERY_DELAY = Duration.ofMinutes(30);
    private static final int ORPHAN_RECOVERY_BATCH = 100;
    /** 123 云盘单文件上限 10 GiB；分片布局与本地暂存一致。 */
    private static final long MAX_OBJECT_SIZE = 10L * 1024 * 1024 * 1024;
    private static final long MIN_PART_SIZE = 1024L * 1024;
    private static final long MAX_PART_SIZE = 512L * 1024 * 1024;
    private static final long RECOMMENDED_PART_SIZE = 8L * 1024 * 1024;
    private static final int MAX_PARTS = 10_000;
    /** 123 云盘下载地址实际有效期未在文档承诺，按保守值对外声明。 */
    private static final Duration READ_GRANT_TTL = Duration.ofMinutes(10);

    private final String providerId;
    private final Pan123StorageProperties properties;
    private final ObjectMapper objectMapper;
    private final OkHttpClient client;
    private final PartStagingArea staging;
    private final Path orphanJournalRoot;
    private final ProviderDescriptor descriptor;

    private volatile String accessToken;
    private volatile Instant accessTokenExpiresAt = Instant.EPOCH;

    public Pan123StorageProvider(String providerId, Pan123StorageProperties properties, ObjectMapper objectMapper) {
        this(providerId, properties, objectMapper, defaultHttpClient());
    }

    public Pan123StorageProvider(
            String providerId,
            Pan123StorageProperties properties,
            ObjectMapper objectMapper,
            OkHttpClient client
    ) {
        this.providerId = providerId;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.client = client;
        this.staging = new PartStagingArea(properties.stagingRoot().resolve("multipart"));
        this.orphanJournalRoot = properties.stagingRoot().resolve("orphan-journal");
        this.descriptor = new ProviderDescriptor(
                providerId,
                "0",
                com.eypasoft.euframe.objectstorage.UploadStrategy.MANAGED_MULTIPART,
                Set.of(
                        StorageCapability.LIST_PARTS,
                        StorageCapability.ABORT_UPLOAD,
                        StorageCapability.HEAD_OBJECT,
                        StorageCapability.TEMPORARY_READ_URL,
                        StorageCapability.DELETE_OBJECT
                ),
                new StorageConstraints(
                        MAX_OBJECT_SIZE, MIN_PART_SIZE, MAX_PART_SIZE, RECOMMENDED_PART_SIZE, MAX_PARTS,
                        Duration.ofMinutes(30), READ_GRANT_TTL
                )
        );
    }

    private static OkHttpClient defaultHttpClient() {
        return new OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .writeTimeout(5, TimeUnit.MINUTES)
                .readTimeout(60, TimeUnit.SECONDS)
                .callTimeout(10, TimeUnit.MINUTES)
                .build();
    }

    @Override
    public ProviderDescriptor describe() {
        return descriptor;
    }

    @Override
    public InitiatedUpload initiateUpload(InitiateUploadCommand command) {
        // 123 云盘的 create 需要整文件 MD5，只能在 complete 阶段调用；
        // 此处仅建立本地暂存上下文，providerUploadId 即暂存 ID。
        StorageConstraints.PartLayout layout = descriptor.constraints().planParts(command.byteSize());
        return new InitiatedUpload(staging.initiate(), layout);
    }

    @Override
    public PartUploadGrant authorizePart(UploadContext upload, int partNumber, long contentLength) {
        throw new UnsupportedStorageOperationException(providerId, "authorizePart");
    }

    @Override
    public StoredPart uploadProxyPart(UploadContext upload, int partNumber, long contentLength, InputStream content) {
        long expected = upload.expectedPartLength(partNumber);
        if (contentLength != expected) {
            throw new ObjectStorageException(ObjectStorageException.ErrorKind.PARTS_INCONSISTENT,
                    "part " + partNumber + " length " + contentLength + " does not match layout " + expected);
        }
        return staging.writePart(upload.providerUploadId(), partNumber, contentLength, content);
    }

    @Override
    public List<StoredPart> listParts(UploadContext upload) {
        return staging.listParts(upload.providerUploadId(), upload.totalParts());
    }

    @Override
    public CompletedObject completeUpload(UploadContext upload) {
        if (!staging.exists(upload.providerUploadId())) {
            throw new ObjectStorageException(ObjectStorageException.ErrorKind.UPLOAD_NOT_FOUND,
                    "multipart staging not found");
        }
        Path assembled = staging.assemble(upload);
        Long remoteFileId = null;
        try {
            String md5 = md5(assembled, 0, upload.byteSize());
            CreatedRemoteFile created = createRemoteFile(upload.storageKey(), md5, upload.byteSize());
            if (created.reused()) {
                remoteFileId = requirePositiveFileId(created.fileId());
            } else {
                writeOrphanJournal(new OrphanedUpload(
                        upload.providerUploadId(), created.preuploadId(), null, Instant.now()));
                uploadSlices(assembled, created);
                remoteFileId = pollUploadComplete(created.preuploadId());
                promoteOrphanJournal(upload.providerUploadId(), created.preuploadId(), remoteFileId);
            }
            staging.cleanup(upload.providerUploadId());
            return new CompletedObject(
                    new StorageObjectRef(upload.storageKey(), Long.toString(remoteFileId)),
                    upload.byteSize(), md5);
        } catch (IOException e) {
            if (remoteFileId != null) bestEffortTrash(remoteFileId, e);
            throw new ObjectStorageException(ObjectStorageException.ErrorKind.TRANSIENT,
                    "123Pan managed upload failed", e);
        } catch (RuntimeException e) {
            if (remoteFileId != null) bestEffortTrash(remoteFileId, e);
            throw e;
        }
    }

    /** 注册成功后清理孤儿日志（对象已被数据库权威登记）。 */
    @Override
    public void confirmRegistration(StorageObjectRef object) {
        deleteJournal(fileJournal(parseProviderObjectId(object.providerObjectId())));
    }

    @Override
    public void abortUpload(UploadContext upload) {
        staging.cleanup(upload.providerUploadId());
        // 远端 preupload 若已创建，由孤儿日志定时回收
    }

    @Override
    public Optional<ObjectStat> headObject(StorageObjectRef object) {
        if (object.providerObjectId() == null) return Optional.empty();
        long fileId = parseProviderObjectId(object.providerObjectId());
        try {
            Request request = authorizedRequest(properties.baseUrl() + "/api/v1/file/detail?fileID=" + fileId)
                    .get().build();
            JsonNode data = apiData(executeJson(request));
            if (data.path("trashed").asInt(0) == 1) return Optional.empty();
            long size = data.path("size").asLong(-1);
            if (size < 0) return Optional.empty();
            return Optional.of(new ObjectStat(size, null, data.path("etag").asText(null), null));
        } catch (IOException e) {
            throw new ObjectStorageException(ObjectStorageException.ErrorKind.TRANSIENT,
                    "123Pan head object failed", e);
        }
    }

    @Override
    public InputStream openObjectForInspection(StorageObjectRef object) {
        String url = downloadUrl(object);
        Request request = new Request.Builder().url(url).get().build();
        try {
            Response response = client.newCall(request).execute();
            ResponseBody body = response.body();
            if (!response.isSuccessful() || body == null) {
                int status = response.code();
                response.close();
                throw new ObjectStorageException(ObjectStorageException.ErrorKind.OBJECT_NOT_FOUND,
                        "123Pan download returned HTTP " + status);
            }
            return new FilterInputStream(body.byteStream()) {
                @Override
                public void close() throws IOException {
                    response.close();
                }
            };
        } catch (IOException e) {
            throw new ObjectStorageException(ObjectStorageException.ErrorKind.TRANSIENT,
                    "123Pan download stream failed", e);
        }
    }

    @Override
    public ReadGrant createReadGrant(ReadGrantCommand command) {
        return new ReadGrant(downloadUrl(command.object()), Instant.now().plus(READ_GRANT_TTL));
    }

    private String downloadUrl(StorageObjectRef object) {
        long fileId = parseProviderObjectId(object.providerObjectId());
        try {
            Request request = authorizedRequest(properties.baseUrl() + "/api/v1/file/download_info?fileId=" + fileId)
                    .get().build();
            JsonNode data = apiData(executeJson(request));
            String url = requiredText(data, "downloadUrl");
            URI uri = URI.create(url);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null) {
                throw new IOException("123Pan returned an unsafe download URL");
            }
            return url;
        } catch (IOException e) {
            throw new ObjectStorageException(ObjectStorageException.ErrorKind.TRANSIENT,
                    "123Pan download info failed", e);
        }
    }

    @Override
    public void deleteObject(StorageObjectRef object) {
        long fileId = parseProviderObjectId(object.providerObjectId());
        try {
            trash(fileId);
            deleteJournal(fileJournal(fileId));
        } catch (IOException e) {
            throw new ObjectStorageException(ObjectStorageException.ErrorKind.TRANSIENT,
                    "123Pan trash failed", e);
        }
    }

    /** 定时兜底：回收超过延迟窗口仍未登记的远端上传（由装配层经任务租约调度）。 */
    @Override
    public void recoverOrphanedUploads() {
        if (!Files.isDirectory(orphanJournalRoot)) return;
        try (var journals = Files.list(orphanJournalRoot)) {
            journals.filter(path -> path.getFileName().toString().endsWith(".json"))
                    .limit(ORPHAN_RECOVERY_BATCH)
                    .forEach(this::recoverOrphanJournal);
        } catch (IOException e) {
            log.warn("Unable to scan 123Pan orphan upload journal", e);
        }
    }

    // ---- 123 OpenAPI 协议 ----

    private CreatedRemoteFile createRemoteFile(String storageKey, String md5, long byteSize) throws IOException {
        ObjectNode body = objectMapper.createObjectNode();
        body.put("parentFileID", 0);
        body.put("filename", "/" + storageKey);
        body.put("etag", md5);
        body.put("size", byteSize);
        body.put("duplicate", 1);
        body.put("containDir", true);
        JsonNode data = apiData(executeJson(authorizedJsonPost(properties.baseUrl() + "/upload/v2/file/create", body)));
        boolean reused = data.path("reuse").asBoolean(false);
        Long fileId = positiveLongOrNull(data, "fileID");
        if (reused) return new CreatedRemoteFile(true, fileId, null, 0, List.of());

        String preuploadId = requiredText(data, "preuploadID");
        long sliceSize = data.path("sliceSize").asLong(0);
        if (sliceSize <= 0 || sliceSize > 1024L * 1024 * 1024) {
            throw new IOException("123Pan returned an invalid slice size");
        }
        JsonNode serversNode = data.path("servers");
        if (!serversNode.isArray() || serversNode.isEmpty()) {
            throw new IOException("123Pan did not return an upload server");
        }
        List<String> servers = new ArrayList<>();
        for (JsonNode server : serversNode) servers.add(validateUploadServer(server.asText()));
        return new CreatedRemoteFile(false, null, preuploadId, sliceSize, List.copyOf(servers));
    }

    private void uploadSlices(Path file, CreatedRemoteFile created) throws IOException {
        long fileSize = Files.size(file);
        long offset = 0;
        int sliceNo = 1;
        String uploadServer = created.servers().getFirst();
        while (offset < fileSize) {
            long length = Math.min(created.sliceSize(), fileSize - offset);
            String sliceMd5 = md5(file, offset, length);
            RequestBody multipart = new MultipartBody.Builder()
                    .setType(MultipartBody.FORM)
                    .addFormDataPart("preuploadID", created.preuploadId())
                    .addFormDataPart("sliceNo", Integer.toString(sliceNo))
                    .addFormDataPart("sliceMD5", sliceMd5)
                    .addFormDataPart("slice", "slice-" + sliceNo, new FileRegionRequestBody(file, offset, length))
                    .build();
            apiData(executeJson(authorizedRequest(uploadServer + "/upload/v2/file/slice").post(multipart).build()));
            offset += length;
            sliceNo++;
        }
    }

    private long pollUploadComplete(String preuploadId) throws IOException {
        for (int attempt = 1; attempt <= properties.completionPollAttempts(); attempt++) {
            Long fileId = completeUploadAttempt(preuploadId);
            if (fileId != null) return fileId;
            if (attempt < properties.completionPollAttempts()) sleepOneSecond();
        }
        throw new IOException("123Pan did not complete the upload within the configured polling window");
    }

    private Long completeUploadAttempt(String preuploadId) throws IOException {
        ObjectNode body = objectMapper.createObjectNode().put("preuploadID", preuploadId);
        JsonNode data = apiData(executeJson(
                authorizedJsonPost(properties.baseUrl() + "/upload/v2/file/upload_complete", body)));
        return data.path("completed").asBoolean(false) ? positiveLongOrNull(data, "fileID") : null;
    }

    private void trash(long fileId) throws IOException {
        ObjectNode body = objectMapper.createObjectNode();
        ArrayNode fileIds = body.putArray("fileIDs");
        fileIds.add(fileId);
        apiData(executeJson(authorizedJsonPost(properties.baseUrl() + "/api/v1/file/trash", body)));
    }

    private Request authorizedJsonPost(String url, ObjectNode body) throws IOException {
        return authorizedRequest(url)
                .post(RequestBody.create(objectMapper.writeValueAsString(body), JSON))
                .build();
    }

    private Request.Builder authorizedRequest(String url) throws IOException {
        return new Request.Builder()
                .url(url)
                .header("Authorization", "Bearer " + accessToken())
                .header("Platform", "open_platform");
    }

    private String accessToken() throws IOException {
        Instant now = Instant.now();
        String current = accessToken;
        if (current != null && now.plus(TOKEN_REFRESH_SKEW).isBefore(accessTokenExpiresAt)) return current;
        synchronized (this) {
            now = Instant.now();
            if (accessToken != null && now.plus(TOKEN_REFRESH_SKEW).isBefore(accessTokenExpiresAt)) return accessToken;
            ObjectNode body = objectMapper.createObjectNode();
            body.put("clientID", properties.clientId());
            body.put("clientSecret", properties.clientSecret());
            Request request = new Request.Builder()
                    .url(properties.baseUrl() + "/api/v1/access_token")
                    .header("Platform", "open_platform")
                    .post(RequestBody.create(objectMapper.writeValueAsString(body), JSON))
                    .build();
            JsonNode data = apiData(executeJson(request));
            String token = requiredText(data, "accessToken");
            String expiredAt = requiredText(data, "expiredAt");
            try {
                this.accessTokenExpiresAt = OffsetDateTime.parse(expiredAt).toInstant();
            } catch (DateTimeParseException e) {
                throw new IOException("123Pan returned an invalid access token expiry", e);
            }
            if (!Instant.now().isBefore(accessTokenExpiresAt)) {
                throw new IOException("123Pan returned an already expired access token");
            }
            this.accessToken = token;
            return token;
        }
    }

    private JsonNode executeJson(Request request) throws IOException {
        IOException lastFailure = null;
        for (int attempt = 1; attempt <= 3; attempt++) {
            try (Response response = client.newCall(request).execute()) {
                ResponseBody responseBody = response.body();
                String payload = responseBody == null ? "" : responseBody.string();
                if (response.isSuccessful()) {
                    if (payload.isBlank()) throw new IOException("123Pan returned an empty response");
                    return objectMapper.readTree(payload);
                }
                if ((response.code() == 429 || response.code() >= 500) && attempt < 3) {
                    sleepBeforeRetry(attempt);
                    continue;
                }
                throw new IOException("123Pan HTTP " + response.code() + ": " + safePayload(payload));
            } catch (IOException e) {
                lastFailure = e;
                if (attempt >= 3) break;
                sleepBeforeRetry(attempt);
            }
        }
        throw lastFailure == null ? new IOException("123Pan request failed") : lastFailure;
    }

    private JsonNode apiData(JsonNode response) throws IOException {
        if (response == null || !response.isObject()) throw new IOException("123Pan returned invalid JSON");
        int code = response.path("code").asInt(Integer.MIN_VALUE);
        if (code != 0) {
            throw new IOException("123Pan API " + code + ": " + safePayload(response.path("message").asText("error")));
        }
        JsonNode data = response.get("data");
        return data == null || data.isNull() ? objectMapper.createObjectNode() : data;
    }

    // ---- 孤儿日志 ----

    private void bestEffortTrash(long fileId, Exception primary) {
        try {
            trash(fileId);
        } catch (Exception cleanupFailure) {
            primary.addSuppressed(cleanupFailure);
            log.warn("Unable to clean up 123Pan object {} after failed upload", fileId);
        }
    }

    private void recoverOrphanJournal(Path journal) {
        try {
            OrphanedUpload orphan = objectMapper.readValue(journal.toFile(), OrphanedUpload.class);
            if (orphan.createdAt().plus(ORPHAN_RECOVERY_DELAY).isAfter(Instant.now())) return;
            Long fileId = orphan.fileId();
            if (fileId == null) fileId = completeUploadAttempt(orphan.preuploadId());
            if (fileId == null) return;
            trash(fileId);
            deleteJournal(journal);
            deleteJournal(fileJournal(fileId));
            log.info("Recovered and trashed orphaned 123Pan upload stagingId={} fileId={}",
                    orphan.stagingId(), fileId);
        } catch (Exception e) {
            log.warn("Unable to recover 123Pan orphan journal {}", journal.getFileName(), e);
        }
    }

    private void writeOrphanJournal(OrphanedUpload orphan) throws IOException {
        Files.createDirectories(orphanJournalRoot);
        Path target = stagingJournal(orphan.stagingId());
        Path temporary = target.resolveSibling(target.getFileName() + ".tmp");
        objectMapper.writeValue(temporary.toFile(), orphan);
        try {
            Files.move(temporary, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (java.nio.file.AtomicMoveNotSupportedException ignored) {
            Files.move(temporary, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private void promoteOrphanJournal(String stagingId, String preuploadId, long fileId) throws IOException {
        writeOrphanJournal(new OrphanedUpload(stagingId, preuploadId, fileId, Instant.now()));
        Files.move(stagingJournal(stagingId), fileJournal(fileId),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }

    private Path stagingJournal(String stagingId) {
        return orphanJournalRoot.resolve("staging-" + stagingId + ".json");
    }

    private Path fileJournal(long fileId) {
        return orphanJournalRoot.resolve("file-" + fileId + ".json");
    }

    private static void deleteJournal(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException e) {
            log.warn("Unable to delete 123Pan orphan journal {}", path.getFileName());
        }
    }

    // ---- 工具 ----

    private String validateUploadServer(String value) throws IOException {
        try {
            URI uri = URI.create(value);
            String host = uri.getHost();
            if (!"https".equalsIgnoreCase(uri.getScheme()) || host == null || uri.getUserInfo() != null) {
                throw new IOException("123Pan returned an unsafe upload server");
            }
            String normalizedHost = host.toLowerCase();
            boolean allowed = properties.allowedUploadHostSuffixes().stream()
                    .anyMatch(suffix -> normalizedHost.equals(suffix.substring(1)) || normalizedHost.endsWith(suffix));
            if (!allowed) throw new IOException("123Pan returned an untrusted upload server");
            String normalized = uri.toString();
            return normalized.endsWith("/") ? normalized.substring(0, normalized.length() - 1) : normalized;
        } catch (IllegalArgumentException e) {
            throw new IOException("123Pan returned an invalid upload server", e);
        }
    }

    private static long parseProviderObjectId(String value) {
        if (value == null || !value.matches("[1-9][0-9]{0,18}")) {
            throw new ObjectStorageException(ObjectStorageException.ErrorKind.OBJECT_NOT_FOUND,
                    "123Pan provider object ID is invalid");
        }
        return Long.parseLong(value);
    }

    private static String requiredText(JsonNode node, String field) throws IOException {
        String value = node.path(field).asText("").trim();
        if (value.isEmpty()) throw new IOException("123Pan response is missing " + field);
        return value;
    }

    private static Long positiveLongOrNull(JsonNode node, String field) {
        if (!node.has(field) || !node.path(field).canConvertToLong()) return null;
        long value = node.path(field).asLong();
        return value > 0 ? value : null;
    }

    private static long requirePositiveFileId(Long value) throws IOException {
        if (value == null || value <= 0) throw new IOException("123Pan response is missing fileID");
        return value;
    }

    private static String md5(Path file, long offset, long length) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("MD5");
            ByteBuffer buffer = ByteBuffer.allocate(64 * 1024);
            long remaining = length;
            long position = offset;
            try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ)) {
                while (remaining > 0) {
                    buffer.clear();
                    buffer.limit((int) Math.min(buffer.capacity(), remaining));
                    int read = channel.read(buffer, position);
                    if (read < 0) throw new IOException("Unexpected end of staged file");
                    if (read == 0) continue;
                    digest.update(buffer.array(), 0, read);
                    position += read;
                    remaining -= read;
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("MD5 algorithm is unavailable", e);
        }
    }

    private static void sleepBeforeRetry(int attempt) throws IOException {
        try {
            Thread.sleep(250L * (1L << Math.max(0, attempt - 1)));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while retrying 123Pan request", e);
        }
    }

    private static void sleepOneSecond() throws IOException {
        try {
            Thread.sleep(1000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while polling 123Pan upload completion", e);
        }
    }

    private static String safePayload(String value) {
        if (value == null || value.isBlank()) return "empty response";
        String compact = value.replaceAll("(?i)(bearer\\s+)[^\\s\\\"']+", "$1[redacted]")
                .replaceAll("(?i)(\\\"?(?:accessToken|clientSecret)\\\"?\\s*[:=]\\s*\\\"?)[^\\\"\\s,}]+",
                        "$1[redacted]")
                .replaceAll("[\\r\\n\\t]+", " ")
                .trim();
        return compact.length() <= 300 ? compact : compact.substring(0, 300);
    }

    private record CreatedRemoteFile(
            boolean reused,
            Long fileId,
            String preuploadId,
            long sliceSize,
            List<String> servers
    ) {
    }

    /** 孤儿日志记录（stagingId 即 providerUploadId）。 */
    record OrphanedUpload(String stagingId, String preuploadId, Long fileId, Instant createdAt) {
    }

    private static final class FileRegionRequestBody extends RequestBody {

        private final Path file;
        private final long offset;
        private final long length;

        private FileRegionRequestBody(Path file, long offset, long length) {
            this.file = file;
            this.offset = offset;
            this.length = length;
        }

        @Override
        public MediaType contentType() {
            return OCTET_STREAM;
        }

        @Override
        public long contentLength() {
            return length;
        }

        @Override
        public void writeTo(BufferedSink sink) throws IOException {
            byte[] bytes = new byte[64 * 1024];
            ByteBuffer buffer = ByteBuffer.wrap(bytes);
            long remaining = length;
            long position = offset;
            try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ)) {
                while (remaining > 0) {
                    buffer.clear();
                    buffer.limit((int) Math.min(bytes.length, remaining));
                    int read = channel.read(buffer, position);
                    if (read < 0) throw new IOException("Unexpected end of staged file");
                    if (read == 0) continue;
                    sink.write(bytes, 0, read);
                    position += read;
                    remaining -= read;
                }
            }
        }
    }
}
