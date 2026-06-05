package com.eypasoft.euframe.common.service.impl;

import com.eypasoft.euframe.common.service.StorageService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import okhttp3.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.util.DigestUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
@ConditionalOnProperty(name = "app.storage.type", havingValue = "123pan")
public class Pan123StorageService implements StorageService {

    @Value("${app.pan123.client-id}")
    private String clientId;

    @Value("${app.pan123.client-secret}")
    private String clientSecret;

    private static final String BASE_URL = "https://open-api.123pan.com";
    private String accessToken;
    private LocalDateTime tokenExpireAt = LocalDateTime.now();

    // 使用 Spring Boot 默认的 JSON 工具
    private final ObjectMapper objectMapper = new ObjectMapper();

    // OkHttp 客户端
    private final OkHttpClient client = new OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(300, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build();

    @Override
    public String upload(MultipartFile file, String folderPath, String fileName) {
        checkToken();

        try {
            long parentId = recursiveMkdir(folderPath);
            String uploadHost = getUploadDomain();
            return singleStepUpload(uploadHost, file, fileName, parentId);

        } catch (Exception e) {
            log.error("123盘上传失败", e);
            throw new RuntimeException("云端上传失败: " + e.getMessage());
        }
    }

    private long recursiveMkdir(String pathStr) throws IOException {
        if (pathStr == null || pathStr.isEmpty()) return 0;

        String[] parts = pathStr.replace("\\", "/").split("/");
        long currentParentId = 0;

        for (String part : parts) {
            if (part.isEmpty()) continue;

            long existId = findFolderId(currentParentId, part);
            if (existId > 0) {
                currentParentId = existId;
            } else {
                currentParentId = mkdir(currentParentId, part);
            }
        }
        return currentParentId;
    }

    private long findFolderId(long parentId, String name) throws IOException {
        String url = BASE_URL + "/api/v2/file/list?parentFileId=" + parentId + "&limit=100&orderBy=file_id&orderDirection=desc";
        JsonNode res = executeGet(url);

        if (res.get("code").asInt() == 0) {
            JsonNode list = res.get("data").get("fileList");
            if (list != null && list.isArray()) {
                for (JsonNode item : list) {
                    // type=1 文件夹, trashed=0 未删除
                    if (item.get("type").asInt() == 1
                            && name.equals(item.get("filename").asText())
                            && item.get("trashed").asInt() == 0) {
                        return item.get("fileId").asLong();
                    }
                }
            }
        }
        return 0;
    }

    private long mkdir(long parentId, String name) throws IOException {
        String url = BASE_URL + "/upload/v1/file/mkdir";
        ObjectNode body = objectMapper.createObjectNode();
        body.put("name", name);
        body.put("parentID", parentId);

        JsonNode res = executePostJson(url, body);
        if (res.get("code").asInt() == 0) {
            return res.get("data").get("dirID").asLong();
        }
        throw new IOException("创建目录失败: " + res.get("message").asText());
    }

    private String getUploadDomain() throws IOException {
        String url = BASE_URL + "/upload/v2/file/domain";
        JsonNode res = executeGet(url);
        if (res.get("code").asInt() == 0) {
            JsonNode domains = res.get("data");
            if (domains.isArray() && domains.size() > 0) {
                return domains.get(0).asText();
            }
        }
        throw new IOException("获取上传域名失败");
    }

    private String singleStepUpload(String host, MultipartFile file, String filename, long parentId) throws IOException {
        String url = host + "/upload/v2/file/single/create";

        String md5 = DigestUtils.md5DigestAsHex(file.getInputStream());

        // OkHttp 4.x 推荐写法：内容在前、MediaType 在后（Kotlin 扩展函数风格）。
        // 旧的 create(MediaType, byte[]) 已被 @Deprecated 标记。
        RequestBody fileBody = RequestBody.create(
                file.getBytes(),
                MediaType.parse("application/octet-stream")
        );

        RequestBody requestBody = new MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("parentFileID", String.valueOf(parentId))
                .addFormDataPart("filename", filename)
                .addFormDataPart("etag", md5)
                .addFormDataPart("size", String.valueOf(file.getSize()))
                .addFormDataPart("file", filename, fileBody)
                .build();

        Request request = new Request.Builder()
                .url(url)
                .addHeader("Authorization", accessToken)
                .addHeader("Platform", "open_platform")
                .post(requestBody)
                .build();

        try (Response response = client.newCall(request).execute()) {
            String respStr = response.body().string();
            JsonNode res = objectMapper.readTree(respStr);

            if (res.get("code").asInt() == 0) {
                long fileId = res.get("data").get("fileID").asLong();
                return getDownloadUrl(fileId);
            }
            throw new IOException("上传API错误: " + res.get("message").asText());
        }
    }

    // 【修改】使用 download_info 接口获取链接 (无需开启直链空间)
    private String getDownloadUrl(long fileId) throws IOException {
        String url = BASE_URL + "/api/v1/file/download_info?fileId=" + fileId;
        JsonNode res = executeGet(url);

        if (res.get("code").asInt() == 0) {
            return res.get("data").get("downloadUrl").asText();
        }

        log.warn("获取下载链接失败: {}", res.get("message").asText());
        throw new IOException("无法获取文件链接: " + res.get("message").asText());
    }

    private synchronized void checkToken() {
        if (accessToken == null || LocalDateTime.now().isAfter(tokenExpireAt)) {
            try {
                String url = BASE_URL + "/api/v1/access_token";
                ObjectNode body = objectMapper.createObjectNode();
                body.put("clientID", clientId);
                body.put("clientSecret", clientSecret);

                JsonNode res = executePostJson(url, body);
                if (res.get("code").asInt() == 0) {
                    JsonNode data = res.get("data");
                    this.accessToken = data.get("accessToken").asText();
                    this.tokenExpireAt = LocalDateTime.now().plusHours(1);
                } else {
                    throw new RuntimeException("Token 刷新失败: " + res.get("message").asText());
                }
            } catch (Exception e) {
                throw new RuntimeException("123盘认证失败", e);
            }
        }
    }

    private JsonNode executeGet(String url) throws IOException {
        Request.Builder builder = new Request.Builder().url(url).get();
        builder.addHeader("Platform", "open_platform");
        if (accessToken != null) builder.addHeader("Authorization", accessToken);

        try (Response response = client.newCall(builder.build()).execute()) {
            return objectMapper.readTree(response.body().string());
        }
    }

    private JsonNode executePostJson(String url, ObjectNode jsonBody) throws IOException {
        // OkHttp 4.x：内容在前、MediaType 在后。旧 create(MediaType, String) 已 @Deprecated。
        RequestBody body = RequestBody.create(
                objectMapper.writeValueAsString(jsonBody),
                MediaType.parse("application/json")
        );

        Request.Builder builder = new Request.Builder().url(url).post(body);
        builder.addHeader("Platform", "open_platform");
        if (accessToken != null) builder.addHeader("Authorization", accessToken);

        try (Response response = client.newCall(builder.build()).execute()) {
            return objectMapper.readTree(response.body().string());
        }
    }
}
