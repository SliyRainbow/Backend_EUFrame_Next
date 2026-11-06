package com.eypasoft.euframe.objectstorage.pan123;

import com.eypasoft.euframe.objectstorage.ObjectStat;
import com.eypasoft.euframe.objectstorage.ObjectStorageException;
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

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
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
import java.util.Locale;
import java.util.Optional;

/**
 * The 123 云盘 OpenAPI over HTTP: the platform access token (fetched and refreshed here, never handed to browsers),
 * the response envelope, retries of throttled or failed calls, and the endpoints the storage provider uses.
 * Addresses the platform hands back (upload servers, download links) are checked before anything goes to them,
 * and error messages are stripped of tokens and secrets.
 */
final class Pan123OpenApiClient {

    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
    private static final MediaType OCTET_STREAM = MediaType.get("application/octet-stream");
    private static final Duration TOKEN_REFRESH_SKEW = Duration.ofMinutes(2);
    private static final int ATTEMPTS = 3;
    private static final long MAX_SLICE_SIZE = 1024L * 1024 * 1024;

    private final Pan123StorageProperties properties;
    private final ObjectMapper objectMapper;
    private final OkHttpClient http;

    private volatile String accessToken;
    private volatile Instant accessTokenExpiresAt = Instant.EPOCH;

    Pan123OpenApiClient(Pan123StorageProperties properties, ObjectMapper objectMapper, OkHttpClient http) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.http = http;
    }

    /** Starts a file at {@code /storageKey}; the platform may instead reuse an identical file it already holds. */
    CreatedFile createFile(String storageKey, String md5, long byteSize) throws IOException {
        ObjectNode body = objectMapper.createObjectNode();
        body.put("parentFileID", 0);
        body.put("filename", "/" + storageKey);
        body.put("etag", md5);
        body.put("size", byteSize);
        body.put("duplicate", 1);
        body.put("containDir", true);
        JsonNode data = apiData(executeJson(authorizedJsonPost(properties.baseUrl() + "/upload/v2/file/create", body)));
        if (data.path("reuse").asBoolean(false)) return new CreatedFile(true, positiveLongOrNull(data, "fileID"), null, 0, List.of());

        String preuploadId = requiredText(data, "preuploadID");
        long sliceSize = data.path("sliceSize").asLong(0);
        if (sliceSize <= 0 || sliceSize > MAX_SLICE_SIZE) throw new IOException("123Pan returned an invalid slice size");
        JsonNode serversNode = data.path("servers");
        if (!serversNode.isArray() || serversNode.isEmpty()) throw new IOException("123Pan did not return an upload server");
        List<String> servers = new ArrayList<>();
        for (JsonNode server : serversNode) servers.add(trustedUploadServer(server.asText()));
        return new CreatedFile(false, null, preuploadId, sliceSize, List.copyOf(servers));
    }

    void uploadSlices(Path file, CreatedFile created) throws IOException {
        long fileSize = Files.size(file);
        long offset = 0;
        int sliceNo = 1;
        String uploadServer = created.servers().getFirst();
        while (offset < fileSize) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("upload execution cancelled");
            long length = Math.min(created.sliceSize(), fileSize - offset);
            RequestBody multipart = new MultipartBody.Builder()
                    .setType(MultipartBody.FORM)
                    .addFormDataPart("preuploadID", created.preuploadId())
                    .addFormDataPart("sliceNo", Integer.toString(sliceNo))
                    .addFormDataPart("sliceMD5", md5(file, offset, length))
                    .addFormDataPart("slice", "slice-" + sliceNo, new FileRegionRequestBody(file, offset, length))
                    .build();
            apiData(executeJson(authorizedRequest(uploadServer + "/upload/v2/file/slice").post(multipart).build()));
            offset += length;
            sliceNo++;
        }
    }

    /** Asks once a second, up to the configured number of times, whether the platform has assembled the file. */
    long awaitUploadComplete(String preuploadId) throws IOException {
        for (int attempt = 1; attempt <= properties.completionPollAttempts(); attempt++) {
            Long fileId = tryCompleteUpload(preuploadId);
            if (fileId != null) return fileId;
            if (attempt < properties.completionPollAttempts()) sleep(Duration.ofSeconds(1), "polling 123Pan upload completion");
        }
        throw new IOException("123Pan did not complete the upload within the configured polling window");
    }

    /** The file ID once the platform has assembled the upload; empty while it is still working on it. */
    Long tryCompleteUpload(String preuploadId) throws IOException {
        ObjectNode body = objectMapper.createObjectNode().put("preuploadID", preuploadId);
        JsonNode data = apiData(executeJson(
                authorizedJsonPost(properties.baseUrl() + "/upload/v2/file/upload_complete", body)));
        return data.path("completed").asBoolean(false) ? positiveLongOrNull(data, "fileID") : null;
    }

    void trash(long fileId) throws IOException {
        ObjectNode body = objectMapper.createObjectNode();
        ArrayNode fileIds = body.putArray("fileIDs");
        fileIds.add(fileId);
        apiData(executeJson(authorizedJsonPost(properties.baseUrl() + "/api/v1/file/trash", body)));
    }

    /** Size and etag of a file that is not in the trash. */
    Optional<ObjectStat> stat(long fileId) throws IOException {
        Request request = authorizedRequest(properties.baseUrl() + "/api/v1/file/detail?fileID=" + fileId).get().build();
        JsonNode data = apiData(executeJson(request));
        if (data.path("trashed").asInt(0) == 1) return Optional.empty();
        long size = data.path("size").asLong(-1);
        if (size < 0) return Optional.empty();
        return Optional.of(new ObjectStat(size, null, data.path("etag").asText(null), null));
    }

    /** A temporary https download link without credentials in it. */
    String downloadUrl(long fileId) throws IOException {
        Request request = authorizedRequest(properties.baseUrl() + "/api/v1/file/download_info?fileId=" + fileId)
                .get().build();
        JsonNode data = apiData(executeJson(request));
        String url = requiredText(data, "downloadUrl");
        URI uri = URI.create(url);
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null) {
            throw new IOException("123Pan returned an unsafe download URL");
        }
        return url;
    }

    /** Reads a download link; closing the stream releases the HTTP response. */
    InputStream openDownload(String url) throws IOException {
        return openDownload(url, null);
    }

    InputStream openDownload(String url, com.eypasoft.euframe.objectstorage.ObjectReadRange range) throws IOException {
        Request.Builder request = new Request.Builder().url(url).get();
        if (range != null) request.header("Range", range.requestHeader()).header("Accept-Encoding", "identity");
        Response response = http.newCall(request.build()).execute();
        ResponseBody body = response.body();
        if (!response.isSuccessful() || body == null) {
            int status = response.code();
            response.close();
            throw new ObjectStorageException(ObjectStorageException.ErrorKind.OBJECT_NOT_FOUND,
                    "123Pan download returned HTTP " + status);
        }
        if (range != null && (response.code() != 206 || body.contentLength() != range.length()
                || !range.responseHeader().equals(response.header("Content-Range")))) {
            response.close();
            throw new ObjectStorageException(ObjectStorageException.ErrorKind.TRANSIENT,
                    "123Pan did not return the requested range");
        }
        return new FilterInputStream(body.byteStream()) {
            @Override
            public void close() throws IOException {
                response.close();
            }
        };
    }

    /** An upload server the platform named, if it is https on one of the allowed host suffixes. */
    String trustedUploadServer(String value) throws IOException {
        try {
            URI uri = URI.create(value);
            String host = uri.getHost();
            if (!"https".equalsIgnoreCase(uri.getScheme()) || host == null || uri.getUserInfo() != null) {
                throw new IOException("123Pan returned an unsafe upload server");
            }
            String normalizedHost = host.toLowerCase(Locale.ROOT);
            boolean allowed = properties.allowedUploadHostSuffixes().stream()
                    .anyMatch(suffix -> normalizedHost.equals(suffix.substring(1)) || normalizedHost.endsWith(suffix));
            if (!allowed) throw new IOException("123Pan returned an untrusted upload server");
            String normalized = uri.toString();
            return normalized.endsWith("/") ? normalized.substring(0, normalized.length() - 1) : normalized;
        } catch (IllegalArgumentException invalid) {
            throw new IOException("123Pan returned an invalid upload server", invalid);
        }
    }

    /** Hex MD5 of a byte range of a staged file, as the platform's create and slice calls expect. */
    static String md5(Path file, long offset, long length) throws IOException {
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
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("MD5 algorithm is unavailable", unavailable);
        }
    }

    private Request authorizedJsonPost(String url, ObjectNode body) throws IOException {
        return authorizedRequest(url).post(RequestBody.create(objectMapper.writeValueAsString(body), JSON)).build();
    }

    private Request.Builder authorizedRequest(String url) throws IOException {
        return new Request.Builder()
                .url(url)
                .header("Authorization", "Bearer " + accessToken())
                .header("Platform", "open_platform");
    }

    private String accessToken() throws IOException {
        String current = accessToken;
        if (current != null && Instant.now().plus(TOKEN_REFRESH_SKEW).isBefore(accessTokenExpiresAt)) return current;
        synchronized (this) {
            if (accessToken != null && Instant.now().plus(TOKEN_REFRESH_SKEW).isBefore(accessTokenExpiresAt)) {
                return accessToken;
            }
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
            try {
                accessTokenExpiresAt = OffsetDateTime.parse(requiredText(data, "expiredAt")).toInstant();
            } catch (DateTimeParseException invalid) {
                throw new IOException("123Pan returned an invalid access token expiry", invalid);
            }
            if (!Instant.now().isBefore(accessTokenExpiresAt)) {
                throw new IOException("123Pan returned an already expired access token");
            }
            accessToken = token;
            return token;
        }
    }

    /** Throttled (429) and server errors are retried with backoff; anything else fails at once. */
    private JsonNode executeJson(Request request) throws IOException {
        IOException lastFailure = null;
        for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
            try (Response response = http.newCall(request).execute()) {
                ResponseBody responseBody = response.body();
                String payload = responseBody == null ? "" : responseBody.string();
                if (response.isSuccessful()) {
                    if (payload.isBlank()) throw new IOException("123Pan returned an empty response");
                    return objectMapper.readTree(payload);
                }
                if ((response.code() == 429 || response.code() >= 500) && attempt < ATTEMPTS) {
                    backOff(attempt);
                    continue;
                }
                throw new IOException("123Pan HTTP " + response.code() + ": " + safePayload(payload));
            } catch (IOException failure) {
                lastFailure = failure;
                if (attempt >= ATTEMPTS) break;
                backOff(attempt);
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

    private static void backOff(int attempt) throws IOException {
        sleep(Duration.ofMillis(250L * (1L << Math.max(0, attempt - 1))), "retrying 123Pan request");
    }

    private static void sleep(Duration duration, String purpose) throws IOException {
        try {
            Thread.sleep(duration.toMillis());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while " + purpose, interrupted);
        }
    }

    /** Error text from the platform, without bearer tokens, access tokens or client secrets, and kept short. */
    private static String safePayload(String value) {
        if (value == null || value.isBlank()) return "empty response";
        String compact = value.replaceAll("(?i)(bearer\\s+)[^\\s\\\"']+", "$1[redacted]")
                .replaceAll("(?i)(\\\"?(?:accessToken|clientSecret)\\\"?\\s*[:=]\\s*\\\"?)[^\\\"\\s,}]+",
                        "$1[redacted]")
                .replaceAll("[\\r\\n\\t]+", " ")
                .trim();
        return compact.length() <= 300 ? compact : compact.substring(0, 300);
    }

    /** What the platform answered to create: a reused file, or a preupload to send slices to. */
    record CreatedFile(boolean reused, Long fileId, String preuploadId, long sliceSize, List<String> servers) {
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
