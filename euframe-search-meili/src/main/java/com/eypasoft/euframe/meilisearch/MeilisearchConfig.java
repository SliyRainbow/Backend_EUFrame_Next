package com.eypasoft.euframe.meilisearch;

import java.time.Duration;

/**
 * Meilisearch 检索引擎连接与熔断参数。
 *
 * <p>当 {@code enabled} 为 {@code false} 或 {@code baseUrl} 为空时，客户端不初始化底层网络连接器，
 * 搜索适配器直接退回关系型数据库检索。</p>
 *
 * @param enabled         是否启用 Meilisearch 检索与后台增量索引同步
 * @param baseUrl         Meilisearch 服务根地址（例如 {@code http://127.0.0.1:7700}）
 * @param apiKey          Master Key 或具备读写权限的 API Key
 * @param indexPrefix     索引名前缀（用于多环境隔离，例如 {@code euframe_}）
 * @param connectTimeout  TCP 建连超时时间
 * @param readTimeout     在线查询请求超时时间（超时立即进入熔断冷却并回退数据库）
 * @param writeTimeout    后台批量写入与索引配置请求超时时间
 * @param circuitCooldown 探测到连接或服务端故障后的单调时钟熔断冷却窗口
 */
public record MeilisearchConfig(
        boolean enabled,
        String baseUrl,
        String apiKey,
        String indexPrefix,
        Duration connectTimeout,
        Duration readTimeout,
        Duration writeTimeout,
        Duration circuitCooldown
) {
    public MeilisearchConfig {
        baseUrl = normalizeBaseUrl(baseUrl);
        apiKey = apiKey == null ? "" : apiKey.trim();
        indexPrefix = indexPrefix == null || indexPrefix.isBlank() ? "euframe_" : indexPrefix.trim();
        connectTimeout = connectTimeout == null || connectTimeout.isNegative() || connectTimeout.isZero()
                ? Duration.ofMillis(1500) : connectTimeout;
        readTimeout = readTimeout == null || readTimeout.isNegative() || readTimeout.isZero()
                ? Duration.ofMillis(2500) : readTimeout;
        writeTimeout = writeTimeout == null || writeTimeout.isNegative() || writeTimeout.isZero()
                ? Duration.ofSeconds(15) : writeTimeout;
        circuitCooldown = circuitCooldown == null || circuitCooldown.isNegative() || circuitCooldown.isZero()
                ? Duration.ofSeconds(15) : circuitCooldown;
    }

    public static MeilisearchConfig disabled() {
        return new MeilisearchConfig(false, "", "", "euframe_",
                Duration.ofMillis(1500), Duration.ofMillis(2500), Duration.ofSeconds(15), Duration.ofSeconds(15));
    }

    public boolean isConfigured() {
        return enabled && !baseUrl.isEmpty();
    }

    public String indexName(String suffix) {
        return indexPrefix + suffix;
    }

    private static String normalizeBaseUrl(String raw) {
        if (raw == null) return "";
        String trimmed = raw.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }
}
