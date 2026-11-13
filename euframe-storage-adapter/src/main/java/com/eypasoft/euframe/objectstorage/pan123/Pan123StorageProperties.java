package com.eypasoft.euframe.objectstorage.pan123;

import java.net.URI;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.Locale;

/**
 * 123 云盘 OpenAPI 连接配置，由存储位置装配层提供。
 *
 * @param clientId                 开放平台 client ID
 * @param clientSecret             开放平台 client secret
 * @param baseUrl                  OpenAPI 基础地址
 * @param stagingRoot              分片暂存目录
 * @param completionPollAttempts   upload_complete 轮询次数（每秒一次）
 * @param allowedUploadHostSuffixes 上传服务器域名后缀白名单
 */
public record Pan123StorageProperties(
        String clientId,
        String clientSecret,
        String baseUrl,
        Path stagingRoot,
        int completionPollAttempts,
        Set<String> allowedUploadHostSuffixes
) {
    public Pan123StorageProperties {
        clientId = requireSecret(clientId, "123Pan client ID");
        clientSecret = requireSecret(clientSecret, "123Pan client secret");
        baseUrl = validateBaseUrl(baseUrl);
        if (stagingRoot == null) throw new IllegalArgumentException("stagingRoot must not be null");
        stagingRoot = stagingRoot.toAbsolutePath().normalize();
        if (completionPollAttempts < 1 || completionPollAttempts > 600) {
            throw new IllegalArgumentException("completion poll attempts must be between 1 and 600");
        }
        allowedUploadHostSuffixes = validateSuffixes(allowedUploadHostSuffixes);
    }

    public static Set<String> parseHostSuffixes(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("123Pan upload host allowlist is empty");
        }
        return Arrays.stream(value.split(","))
                .map(String::trim)
                .map(hostSuffix -> hostSuffix.toLowerCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
    }

    private static Set<String> validateSuffixes(Set<String> suffixes) {
        if (suffixes == null || suffixes.isEmpty()) {
            throw new IllegalArgumentException("123Pan upload host allowlist is empty");
        }
        Set<String> normalized = suffixes.stream()
                .map(String::trim)
                .map(hostSuffix -> hostSuffix.toLowerCase(Locale.ROOT))
                .filter(item -> item.matches("\\.[a-z0-9.-]+"))
                .collect(Collectors.toUnmodifiableSet());
        if (normalized.isEmpty()) throw new IllegalArgumentException("123Pan upload host allowlist is invalid");
        return normalized;
    }

    private static String validateBaseUrl(String value) {
        String normalized = value == null ? "" : value.trim();
        URI uri = URI.create(normalized);
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null) {
            throw new IllegalArgumentException("123Pan base URL must be an HTTPS origin");
        }
        return normalized.endsWith("/") ? normalized.substring(0, normalized.length() - 1) : normalized;
    }

    private static String requireSecret(String value, String name) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " must not be blank");
        return value.trim();
    }

    /** toString 不输出凭据。 */
    @Override
    public String toString() {
        return "Pan123StorageProperties[baseUrl=" + baseUrl + ", stagingRoot=" + stagingRoot + "]";
    }
}
