package com.eypasoft.euframe.common.service.impl;

import com.eypasoft.euframe.common.service.StorageService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.BufferedSink;
import okio.Okio;
import okio.Source;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.util.DigestUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.concurrent.TimeUnit;

/**
 * Small-image storage used by the legacy avatar/banner endpoint.
 * Content media uses the dedicated MediaStorageProvider boundary instead.
 */
@Slf4j
@Service
@ConditionalOnProperty(name = "app.storage.type", havingValue = "123pan")
public class Pan123StorageService implements StorageService {

    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
    private static final MediaType OCTET_STREAM = MediaType.get("application/octet-stream");
    private static final Duration TOKEN_REFRESH_SKEW = Duration.ofMinutes(2);

    private final String clientId;
    private final String clientSecret;
    private final String baseUrl;
    private final ObjectMapper objectMapper;
    private final OkHttpClient client;

    private volatile String accessToken;
    private volatile Instant tokenExpiresAt = Instant.EPOCH;

    public Pan123StorageService(
            ObjectMapper objectMapper,
            @Value("${app.pan123.client-id}") String clientId,
            @Value("${app.pan123.client-secret}") String clientSecret,
            @Value("${app.pan123.base-url:https://open-api.123pan.com}") String baseUrl
    ) {
        this.objectMapper = objectMapper;
        this.clientId = requireText(clientId, "123Pan client ID");
        this.clientSecret = requireText(clientSecret, "123Pan client secret");
        this.baseUrl = validateBaseUrl(baseUrl);
        this.client = new OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .writeTimeout(2, TimeUnit.MINUTES)
                .readTimeout(60, TimeUnit.SECONDS)
                .callTimeout(3, TimeUnit.MINUTES)
                .build();
    }

    @Override
    public String upload(MultipartFile file, String folderPath, String fileName) {
        if (file == null || file.isEmpty()) throw new IllegalArgumentException("File must not be empty");
        String remotePath = safeRemotePath(folderPath, fileName);
        try {
            String md5;
            try (InputStream input = file.getInputStream()) {
                md5 = DigestUtils.md5DigestAsHex(input);
            }
            String uploadDomain = uploadDomain();
            RequestBody multipart = new MultipartBody.Builder()
                    .setType(MultipartBody.FORM)
                    .addFormDataPart("parentFileID", "0")
                    .addFormDataPart("filename", "/" + remotePath)
                    .addFormDataPart("etag", md5)
                    .addFormDataPart("size", Long.toString(file.getSize()))
                    .addFormDataPart("duplicate", "1")
                    .addFormDataPart("containDir", "true")
                    .addFormDataPart("file", fileName, new MultipartFileRequestBody(file))
                    .build();
            Request request = authorized(uploadDomain + "/upload/v2/file/single/create")
                    .post(multipart)
                    .build();
            JsonNode data = apiData(executeJson(request));
            long fileId = data.path("fileID").asLong(0);
            if (fileId <= 0 || !data.path("completed").asBoolean(false)) {
                throw new IOException("123Pan did not complete the image upload");
            }
            return downloadUrl(fileId);
        } catch (IOException exception) {
            log.error("123Pan image upload failed path={} size={}", remotePath, file.getSize(), exception);
            throw new IllegalStateException("Cloud image upload failed", exception);
        }
    }

    private String uploadDomain() throws IOException {
        Request request = authorized(baseUrl + "/upload/v2/file/domain").get().build();
        JsonNode data = apiData(executeJson(request));
        if (!data.isArray() || data.isEmpty()) throw new IOException("123Pan did not return an upload domain");
        return validateUploadDomain(data.get(0).asText());
    }

    private String downloadUrl(long fileId) throws IOException {
        Request request = authorized(baseUrl + "/api/v1/file/download_info?fileId=" + fileId).get().build();
        String value = apiData(executeJson(request)).path("downloadUrl").asText("").trim();
        URI uri = URI.create(value);
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null) {
            throw new IOException("123Pan returned an unsafe download URL");
        }
        return value;
    }

    private Request.Builder authorized(String url) throws IOException {
        return new Request.Builder()
                .url(url)
                .header("Authorization", "Bearer " + accessToken())
                .header("Platform", "open_platform");
    }

    private String accessToken() throws IOException {
        Instant now = Instant.now();
        if (accessToken != null && now.plus(TOKEN_REFRESH_SKEW).isBefore(tokenExpiresAt)) return accessToken;
        synchronized (this) {
            now = Instant.now();
            if (accessToken != null && now.plus(TOKEN_REFRESH_SKEW).isBefore(tokenExpiresAt)) return accessToken;
            ObjectNode body = objectMapper.createObjectNode();
            body.put("clientID", clientId);
            body.put("clientSecret", clientSecret);
            Request request = new Request.Builder()
                    .url(baseUrl + "/api/v1/access_token")
                    .header("Platform", "open_platform")
                    .post(RequestBody.create(objectMapper.writeValueAsString(body), JSON))
                    .build();
            JsonNode data = apiData(executeJson(request));
            String token = data.path("accessToken").asText("").trim();
            String expiredAt = data.path("expiredAt").asText("").trim();
            if (token.isEmpty() || expiredAt.isEmpty()) throw new IOException("123Pan token response is incomplete");
            try {
                tokenExpiresAt = OffsetDateTime.parse(expiredAt).toInstant();
            } catch (DateTimeParseException exception) {
                throw new IOException("123Pan token expiry is invalid", exception);
            }
            if (!Instant.now().isBefore(tokenExpiresAt)) throw new IOException("123Pan returned an expired token");
            accessToken = token;
            return token;
        }
    }

    private JsonNode executeJson(Request request) throws IOException {
        try (Response response = client.newCall(request).execute()) {
            ResponseBody body = response.body();
            String payload = body == null ? "" : body.string();
            if (!response.isSuccessful()) {
                throw new IOException("123Pan HTTP " + response.code() + ": " + safePayload(payload));
            }
            if (payload.isBlank()) throw new IOException("123Pan returned an empty response");
            return objectMapper.readTree(payload);
        }
    }

    private JsonNode apiData(JsonNode response) throws IOException {
        int code = response.path("code").asInt(Integer.MIN_VALUE);
        if (code != 0) {
            throw new IOException("123Pan API " + code + ": " + safePayload(response.path("message").asText("error")));
        }
        JsonNode data = response.get("data");
        return data == null || data.isNull() ? objectMapper.createObjectNode() : data;
    }

    private static String safeRemotePath(String folderPath, String fileName) {
        String folder = folderPath == null ? "" : folderPath.replace('\\', '/').replaceAll("^/+|/+$", "");
        String name = fileName == null ? "" : fileName.trim();
        if (folder.contains("..") || !folder.matches("[A-Za-z0-9/_-]*")) {
            throw new IllegalArgumentException("Unsafe cloud folder path");
        }
        if (name.isEmpty() || name.length() > 255 || name.contains("..")
                || name.matches(".*[\\\"\\\\/:*?|><].*")) {
            throw new IllegalArgumentException("Unsafe cloud file name");
        }
        return folder.isEmpty() ? name : folder + "/" + name;
    }

    private static String validateBaseUrl(String value) {
        String normalized = requireText(value, "123Pan base URL");
        URI uri = URI.create(normalized);
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null) {
            throw new IllegalArgumentException("123Pan base URL must be an HTTPS origin");
        }
        return normalized.endsWith("/") ? normalized.substring(0, normalized.length() - 1) : normalized;
    }

    private static String validateUploadDomain(String value) throws IOException {
        URI uri = URI.create(value);
        String host = uri.getHost();
        if (!"https".equalsIgnoreCase(uri.getScheme()) || host == null || uri.getUserInfo() != null
                || !(host.endsWith(".123242.com") || host.endsWith(".123pan.com"))) {
            throw new IOException("123Pan returned an untrusted upload domain");
        }
        String normalized = uri.toString();
        return normalized.endsWith("/") ? normalized.substring(0, normalized.length() - 1) : normalized;
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " must not be blank");
        return value.trim();
    }

    private static String safePayload(String value) {
        if (value == null || value.isBlank()) return "empty response";
        String compact = value.replaceAll("[\\r\\n\\t]+", " ").trim();
        return compact.length() <= 300 ? compact : compact.substring(0, 300);
    }

    private static final class MultipartFileRequestBody extends RequestBody {

        private final MultipartFile file;

        private MultipartFileRequestBody(MultipartFile file) {
            this.file = file;
        }

        @Override
        public MediaType contentType() {
            return OCTET_STREAM;
        }

        @Override
        public long contentLength() {
            return file.getSize();
        }

        @Override
        public void writeTo(BufferedSink sink) throws IOException {
            try (InputStream input = file.getInputStream(); Source source = Okio.source(input)) {
                sink.writeAll(source);
            }
        }
    }
}
