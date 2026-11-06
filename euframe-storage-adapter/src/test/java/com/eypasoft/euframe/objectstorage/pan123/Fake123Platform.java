package com.eypasoft.euframe.objectstorage.pan123;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import okhttp3.MediaType;
import okhttp3.MultipartReader;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.RecordedRequest;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Just enough of the 123 云盘 OpenAPI for the storage contract: access token, create, slices, completion, file detail,
 * download link, download and trash. It checks what the real platform checks (the bearer token, every slice's MD5,
 * the whole file's MD5 and size), so an adapter that gets the protocol wrong fails here instead of in production.
 */
final class Fake123Platform extends Dispatcher {

    private static final String TOKEN = "fake-platform-token";
    private static final long SLICE_SIZE = 4L * 1024 * 1024;
    private static final Pattern FIELD_NAME = Pattern.compile("name=\"([^\"]+)\"");

    private final ObjectMapper json = new ObjectMapper();
    private final AtomicLong fileIds = new AtomicLong(9_000);
    private final Map<String, Preupload> preuploads = new ConcurrentHashMap<>();
    private final Map<Long, StoredFile> files = new ConcurrentHashMap<>();
    private volatile String origin = "";

    /** Where this platform answers: upload servers and download links point back here. */
    void origin(String origin) {
        this.origin = origin;
    }

    @Override
    public MockResponse dispatch(RecordedRequest request) {
        try {
            String path = request.getRequestUrl().encodedPath();
            if (path.startsWith("/download/")) return download(Long.parseLong(path.substring("/download/".length())), request);
            if (path.equals("/api/v1/access_token")) {
                return ok(Map.of("accessToken", TOKEN, "expiredAt", OffsetDateTime.now().plusHours(1).toString()));
            }
            if (!("Bearer " + TOKEN).equals(request.getHeader("Authorization"))) return refused(401, "missing access token");
            return switch (request.getMethod() + " " + path) {
                case "POST /upload/v2/file/create" -> create(json.readTree(request.getBody().readUtf8()));
                case "POST /upload/v2/file/slice" -> slice(request);
                case "POST /upload/v2/file/upload_complete" ->
                        complete(json.readTree(request.getBody().readUtf8()).path("preuploadID").asText());
                case "GET /api/v1/file/detail" -> detail(Long.parseLong(request.getRequestUrl().queryParameter("fileID")));
                case "GET /api/v1/file/download_info" ->
                        ok(Map.of("downloadUrl", origin + "/download/" + request.getRequestUrl().queryParameter("fileId")));
                case "POST /api/v1/file/trash" -> trash(json.readTree(request.getBody().readUtf8()).path("fileIDs"));
                default -> refused(404, "no such endpoint");
            };
        } catch (Exception broken) {
            return new MockResponse().setResponseCode(500).setBody(String.valueOf(broken));
        }
    }

    private MockResponse create(JsonNode body) throws IOException {
        String preuploadId = UUID.randomUUID().toString();
        preuploads.put(preuploadId, new Preupload(body.path("etag").asText(), body.path("size").asLong(), new TreeMap<>()));
        return ok(Map.of("reuse", false, "preuploadID", preuploadId, "sliceSize", SLICE_SIZE, "servers", List.of(origin)));
    }

    private MockResponse slice(RecordedRequest request) throws IOException {
        MediaType type = MediaType.parse(request.getHeader("Content-Type"));
        if (type == null || type.parameter("boundary") == null) return refused(400, "not multipart");
        Map<String, byte[]> fields = new HashMap<>();
        try (MultipartReader reader = new MultipartReader(request.getBody(), type.parameter("boundary"))) {
            MultipartReader.Part next;
            while ((next = reader.nextPart()) != null) {
                try (MultipartReader.Part part = next) {
                    Matcher name = FIELD_NAME.matcher(String.valueOf(part.headers().get("Content-Disposition")));
                    if (name.find()) fields.put(name.group(1), part.body().readByteArray());
                }
            }
        }
        Preupload preupload = preuploads.get(text(fields, "preuploadID"));
        if (preupload == null) return refused(400, "unknown preupload");
        byte[] slice = fields.getOrDefault("slice", new byte[0]);
        if (!md5(slice).equals(text(fields, "sliceMD5"))) return refused(400, "slice MD5 mismatch");
        preupload.slices().put(Integer.parseInt(text(fields, "sliceNo")), slice);
        return ok(Map.of());
    }

    private MockResponse complete(String preuploadId) throws IOException {
        Preupload preupload = preuploads.remove(preuploadId);
        if (preupload == null) return refused(400, "unknown preupload");
        ByteArrayOutputStream assembled = new ByteArrayOutputStream();
        for (byte[] slice : preupload.slices().values()) assembled.write(slice);
        byte[] content = assembled.toByteArray();
        if (content.length != preupload.size() || !md5(content).equals(preupload.etag())) {
            return refused(400, "assembled file does not match its declared size and MD5");
        }
        long fileId = fileIds.incrementAndGet();
        files.put(fileId, new StoredFile(content, false));
        return ok(Map.of("completed", true, "fileID", fileId));
    }

    private MockResponse detail(long fileId) throws IOException {
        StoredFile file = files.get(fileId);
        if (file == null) return refused(404, "file not found");
        return ok(Map.of("size", file.content().length, "etag", md5(file.content()), "trashed", file.trashed() ? 1 : 0));
    }

    private MockResponse download(long fileId, RecordedRequest request) {
        StoredFile file = files.get(fileId);
        if (file == null || file.trashed()) return new MockResponse().setResponseCode(404);
        String range = request.getHeader("Range");
        if (range != null) {
            Matcher match = Pattern.compile("bytes=(\\d+)-(\\d+)").matcher(range);
            if (!match.matches()) return new MockResponse().setResponseCode(416);
            int start = Integer.parseInt(match.group(1));
            int end = Integer.parseInt(match.group(2));
            if (start < 0 || start > end || end >= file.content().length) return new MockResponse().setResponseCode(416);
            return new MockResponse().setResponseCode(206)
                    .addHeader("Content-Range", "bytes " + start + "-" + end + "/" + file.content().length)
                    .setBody(new okio.Buffer().write(file.content(), start, end - start + 1));
        }
        return new MockResponse().setResponseCode(200).setBody(new okio.Buffer().write(file.content()));
    }

    private MockResponse trash(JsonNode fileIdsNode) throws IOException {
        for (JsonNode fileId : fileIdsNode) files.computeIfPresent(fileId.asLong(), (id, file) -> new StoredFile(file.content(), true));
        return ok(Map.of());
    }

    private MockResponse ok(Map<String, ?> data) throws IOException {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("code", 0);
        envelope.put("message", "ok");
        envelope.put("data", data);
        return new MockResponse().setResponseCode(200).addHeader("Content-Type", "application/json")
                .setBody(json.writeValueAsString(envelope));
    }

    private MockResponse refused(int code, String message) throws IOException {
        return new MockResponse().setResponseCode(200).addHeader("Content-Type", "application/json")
                .setBody(json.writeValueAsString(Map.of("code", code, "message", message)));
    }

    private static String text(Map<String, byte[]> fields, String name) {
        byte[] value = fields.get(name);
        return value == null ? "" : new String(value, java.nio.charset.StandardCharsets.UTF_8);
    }

    private static String md5(byte[] content) {
        try {
            return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(content));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    private record Preupload(String etag, long size, SortedMap<Integer, byte[]> slices) {
    }

    private record StoredFile(byte[] content, boolean trashed) {
    }
}
