package com.eypasoft.euframe.meilisearch;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 基于 JDK 21 原生 {@link HttpClient} 的轻量级 Meilisearch 传输客户端。
 *
 * <p>设计约束：</p>
 * <ul>
 *   <li>当配置未启用时绝不创建底层网络连接器或 Selector 线程；实现 {@link AutoCloseable} 以便容器停机时回收线程资源；</li>
 *   <li>内置基于单调时钟（{@link System#nanoTime()}）的无锁熔断器，规避系统墙钟跳变，且仅在健康探针通过或主查询恢复时复位；</li>
 *   <li>提供临时索引构建与 {@code /swap-indexes} 原子蓝绿切换原语，支持零停机全量重建并彻底清除历史幽灵文档。</li>
 * </ul>
 */
public class MeilisearchClient implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(MeilisearchClient.class);
    private static final TypeReference<List<Map<String, Object>>> HIT_LIST_TYPE = new TypeReference<>() {};
    private static final int MAX_ERROR_BODY_CHARS = 512;

    private final MeilisearchConfig config;
    private final ObjectMapper mapper;
    private final AtomicBoolean circuitTripped = new AtomicBoolean(false);
    private final AtomicLong circuitOpenedAtNanos = new AtomicLong(0L);
    private final Object httpInitLock = new Object();
    private volatile HttpClient http;
    private volatile boolean closed;
    private final boolean ownsHttpClient;

    public MeilisearchClient(MeilisearchConfig config) {
        this.config = config == null ? MeilisearchConfig.disabled() : config;
        this.http = null;
        this.ownsHttpClient = true;
        this.mapper = JsonMapper.builder().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
    }

    public MeilisearchClient(MeilisearchConfig config, HttpClient http) {
        this.config = config == null ? MeilisearchConfig.disabled() : config;
        this.http = Objects.requireNonNull(http, "http must not be null");
        this.ownsHttpClient = false;
        this.mapper = JsonMapper.builder().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
    }

    public MeilisearchConfig config() {
        return config;
    }

    public boolean isConfigured() {
        return config.isConfigured();
    }

    public boolean isCircuitOpen() {
        if (!circuitTripped.get()) return false;
        long elapsedNanos = System.nanoTime() - circuitOpenedAtNanos.get();
        return elapsedNanos < config.circuitCooldown().toNanos();
    }

    /**
     * 判断当前客户端是否可用于在线检索（已启用且未处于熔断冷却期）。
     */
    public boolean isAvailableForQuery() {
        return config.isConfigured() && !isCircuitOpen();
    }

    public void resetCircuit() {
        circuitTripped.set(false);
    }

    public boolean checkHealth() {
        if (!config.isConfigured()) return false;
        try {
            JsonNode node = sendJson("GET", "/health", null, config.readTimeout(), false);
            boolean healthy = "available".equals(node.path("status").asString());
            if (healthy) resetCircuit();
            return healthy;
        } catch (MeilisearchException exception) {
            return false;
        }
    }

    /**
     * 复用主键一致的索引。仅在索引不存在时提交异步创建任务。
     *
     * @return 新建任务编号，已有索引无需等待时返回 {@code -1}
     */
    public long ensureIndex(String indexUid, String primaryKey) {
        try {
            JsonNode index = sendJson("GET", "/indexes/" + encodeSegment(indexUid), null, config.readTimeout(), true);
            if (!primaryKey.equals(index.path("primaryKey").asString())) {
                throw new MeilisearchException("Unexpected primary key for index " + indexUid, 409);
            }
            return -1L;
        } catch (MeilisearchException exception) {
            if (exception.statusCode() != 404) throw exception;
        }
        Map<String, String> payload = Map.of("uid", indexUid, "primaryKey", primaryKey);
        return extractTaskUid(sendJson("POST", "/indexes", payload, config.writeTimeout(), true));
    }

    public long swapIndexes(String firstIndexUid, String secondIndexUid) {
        List<Map<String, List<String>>> payload = List.of(
                Map.of("indexes", List.of(firstIndexUid, secondIndexUid))
        );
        return extractTaskUid(sendJson("POST", "/swap-indexes", payload, config.writeTimeout(), true));
    }

    public long deleteIndex(String indexUid) {
        String path = "/indexes/" + encodeSegment(indexUid);
        try {
            return extractTaskUid(sendJson("DELETE", path, null, config.writeTimeout(), false));
        } catch (MeilisearchException exception) {
            if (exception.statusCode() == 404) return -1L;
            throw exception;
        }
    }

    public long updateSettings(String indexUid, MeiliIndexSettings settings) {
        String path = "/indexes/" + encodeSegment(indexUid) + "/settings";
        return extractTaskUid(sendJson("PATCH", path, settings, config.writeTimeout(), true));
    }

    public long updateSynonyms(String indexUid, Map<String, List<String>> synonyms) {
        String path = "/indexes/" + encodeSegment(indexUid) + "/settings/synonyms";
        Map<String, List<String>> safeSynonyms = synonyms == null ? Map.of() : synonyms;
        return extractTaskUid(sendJson("PUT", path, safeSynonyms, config.writeTimeout(), true));
    }

    public long upsertDocuments(String indexUid, String primaryKey, List<?> documents) {
        if (documents == null || documents.isEmpty()) return -1L;
        String path = "/indexes/" + encodeSegment(indexUid) + "/documents?primaryKey=" + encodeSegment(primaryKey);
        return extractTaskUid(sendJson("POST", path, documents, config.writeTimeout(), true));
    }

    public long deleteDocuments(String indexUid, Collection<String> documentIds) {
        if (documentIds == null || documentIds.isEmpty()) return -1L;
        String path = "/indexes/" + encodeSegment(indexUid) + "/documents/delete-batch";
        return extractTaskUid(sendJson("POST", path, List.copyOf(documentIds), config.writeTimeout(), true));
    }

    public boolean waitForTask(long taskUid, Duration maxWait) {
        if (taskUid < 0) return true;
        long timeoutNanos = (maxWait == null ? Duration.ofSeconds(5) : maxWait).toNanos();
        long effectiveNanos = Math.max(Duration.ofMillis(100).toNanos(), timeoutNanos);
        long startNanos = System.nanoTime();
        String path = "/tasks/" + taskUid;
        while (System.nanoTime() - startNanos < effectiveNanos) {
            JsonNode task = sendJson("GET", path, null, config.writeTimeout(), false);
            String status = task.path("status").asString("");
            if ("succeeded".equals(status)) return true;
            if ("failed".equals(status) || "canceled".equals(status)) {
                log.warn("Meilisearch task {} ended with status={} error={}",
                        taskUid, status, task.path("error").path("message").asString("unknown"));
                return false;
            }
            try {
                Thread.sleep(40L);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return false;
    }

    public long fetchDocumentCount(String indexUid) {
        if (!config.isConfigured()) return 0L;
        String path = "/indexes/" + encodeSegment(indexUid) + "/stats";
        try {
            JsonNode stats = sendJson("GET", path, null, config.readTimeout(), false);
            return stats.path("numberOfDocuments").asLong(0L);
        } catch (MeilisearchException exception) {
            if (exception.statusCode() == 404) return 0L;
            throw exception;
        }
    }

    public MeiliSearchResult search(String indexUid, MeiliSearchQuery query) {
        String path = "/indexes/" + encodeSegment(indexUid) + "/search";
        JsonNode root = sendJson("POST", path, query, config.readTimeout(), true);
        return parseSearchResult(root);
    }

    public List<MeiliSearchResult> multiSearch(List<MeiliFederatedQuery> queries) {
        if (queries == null || queries.isEmpty()) return List.of();
        JsonNode root = sendJson("POST", "/multi-search", Map.of("queries", queries), config.readTimeout(), true);
        JsonNode resultsNode = root.path("results");
        if (!resultsNode.isArray()) return List.of();
        List<MeiliSearchResult> results = new ArrayList<>(resultsNode.size());
        for (JsonNode item : resultsNode) {
            results.add(parseSearchResult(item));
        }
        return List.copyOf(results);
    }

    @Override
    public void close() {
        HttpClient current;
        synchronized (httpInitLock) {
            this.closed = true;
            if (!ownsHttpClient) return;
            current = this.http;
            this.http = null;
        }
        if (current != null) {
            current.close();
        }
    }

    /**
     * 对过滤表达式中的字符串字面量做严格转义并包裹双引号，防止过滤语法注入。
     */
    public static String quoteFilterLiteral(String raw) {
        if (raw == null) return "\"\"";
        String escaped = raw.replace("\\", "\\\\").replace("\"", "\\\"");
        return "\"" + escaped + "\"";
    }

    private HttpClient httpClient() {
        if (this.closed) {
            throw new MeilisearchException("MeilisearchClient has been closed", 0);
        }
        HttpClient existing = this.http;
        if (existing != null) return existing;
        synchronized (httpInitLock) {
            if (this.closed) {
                throw new MeilisearchException("MeilisearchClient has been closed", 0);
            }
            if (this.http == null) {
                this.http = HttpClient.newBuilder()
                        .connectTimeout(config.connectTimeout())
                        .build();
            }
            return this.http;
        }
    }

    private MeiliSearchResult parseSearchResult(JsonNode node) {
        List<Map<String, Object>> hits = node.has("hits") && node.get("hits").isArray()
                ? mapper.convertValue(node.get("hits"), HIT_LIST_TYPE)
                : List.of();
        long total = node.has("totalHits")
                ? node.path("totalHits").asLong(hits.size())
                : node.path("estimatedTotalHits").asLong(hits.size());
        return new MeiliSearchResult(hits, Math.max(total, hits.size()));
    }

    private static long extractTaskUid(JsonNode node) {
        if (node.has("taskUid")) return node.path("taskUid").asLong(-1L);
        if (node.has("uid")) return node.path("uid").asLong(-1L);
        return -1L;
    }

    private JsonNode sendJson(String method, String path, Object body, Duration timeout, boolean participateInCircuit) {
        if (!config.isConfigured()) {
            throw new MeilisearchException("Meilisearch is not configured", 0);
        }
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create(config.baseUrl() + path))
                    .timeout(timeout)
                    .header("Accept", "application/json");
            if (!config.apiKey().isEmpty()) {
                builder.header("Authorization", "Bearer " + config.apiKey());
            }
            if (body == null) {
                builder.method(method, HttpRequest.BodyPublishers.noBody());
            } else {
                byte[] bytes = mapper.writeValueAsBytes(body);
                builder.header("Content-Type", "application/json")
                        .method(method, HttpRequest.BodyPublishers.ofByteArray(bytes));
            }
            HttpResponse<byte[]> response = httpClient().send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
            int status = response.statusCode();
            if (status >= 200 && status < 300) {
                // 仅在熔断冷却窗口自然到期且真实业务请求成功时复位，避免后台轻量 /tasks 轮询在局部慢抖动期提前关闭熔断
                if (participateInCircuit && circuitTripped.get() && !isCircuitOpen()) {
                    resetCircuit();
                }
                byte[] payload = response.body();
                return payload == null || payload.length == 0 ? mapper.createObjectNode() : mapper.readTree(payload);
            }
            if ((status >= 500 || status == 429) && participateInCircuit) {
                tripCircuit("HTTP " + status + " on " + method + " " + path);
            }
            String detail = truncateErrorDetail(response.body());
            throw new MeilisearchException("Meilisearch HTTP " + status + " on " + method + " " + path + ": " + detail, status);
        } catch (IOException exception) {
            if (participateInCircuit) {
                tripCircuit(exception.getClass().getSimpleName() + " on " + method + " " + path);
            }
            throw new MeilisearchException("Meilisearch I/O error on " + method + " " + path, exception);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new MeilisearchException("Meilisearch request interrupted on " + method + " " + path, interrupted);
        }
    }

    private void tripCircuit(String reason) {
        boolean wasOpen = isCircuitOpen();
        circuitOpenedAtNanos.set(System.nanoTime());
        circuitTripped.set(true);
        if (!wasOpen) {
            log.warn("Meilisearch circuit opened for {}ms due to {}; falling back to PostgreSQL search",
                    config.circuitCooldown().toMillis(), reason);
        }
    }

    private static String truncateErrorDetail(byte[] body) {
        if (body == null || body.length == 0) return "";
        String decoded = new String(body, StandardCharsets.UTF_8);
        return decoded.length() <= MAX_ERROR_BODY_CHARS
                ? decoded
                : decoded.substring(0, MAX_ERROR_BODY_CHARS) + "...";
    }

    private static String encodeSegment(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
