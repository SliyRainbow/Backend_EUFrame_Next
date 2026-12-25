package com.eypasoft.euframe.meilisearch;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MeilisearchClientTest {
    private HttpServer server;
    private String baseUrl;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void tearDown() {
        if (server != null) server.stop(0);
    }

    @Test
    void reusesOnlyCompatibleIndexesAndCreatesOnlyMissingOnes() {
        AtomicInteger creates = new AtomicInteger();
        server.createContext("/indexes", exchange -> {
            String path = exchange.getRequestURI().getPath();
            int status;
            String result;
            if ("POST".equals(exchange.getRequestMethod())) {
                creates.incrementAndGet();
                status = 202;
                result = "{\"taskUid\":42}";
            } else if (path.equals("/indexes/absent")) {
                status = 404;
                result = "{\"code\":\"index_not_found\"}";
            } else if (path.equals("/indexes/denied")) {
                status = 403;
                result = "{}";
            } else {
                status = 200;
                result = "{\"primaryKey\":\"docId\"}";
            }
            byte[] bytes = result.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        try (MeilisearchClient client = new MeilisearchClient(new MeilisearchConfig(
                true, baseUrl, "", "euframe_", null, null, null, null))) {
            assertEquals(-1L, client.ensureIndex("articles", "docId"));
            assertEquals(409, assertThrows(MeilisearchException.class,
                    () -> client.ensureIndex("articles", "id")).statusCode());
            assertEquals(403, assertThrows(MeilisearchException.class,
                    () -> client.ensureIndex("denied", "id")).statusCode());
            assertEquals(0, creates.get());
            assertEquals(42L, client.ensureIndex("absent", "id"));
            assertEquals(1, creates.get());
        }
    }

    @Test
    void executesSearchMultiSearchSwapSynonymsAndTaskPollingWithBearerKey() {
        AtomicInteger taskReads = new AtomicInteger();
        server.createContext("/health", exchange -> {
            byte[] body = "{\"status\":\"available\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/indexes/euframe_articles/settings/synonyms", exchange -> {
            assertEquals("Bearer secret-key", exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] body = "{\"taskUid\":77}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(202, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/swap-indexes", exchange -> {
            byte[] body = "{\"taskUid\":88}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(202, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/tasks/77", exchange -> {
            String state = taskReads.incrementAndGet() >= 2 ? "succeeded" : "processing";
            byte[] body = ("{\"uid\":77,\"status\":\"" + state + "\"}").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/indexes/euframe_articles/search", exchange -> {
            byte[] body = "{\"hits\":[{\"articleId\":101},{\"articleId\":\"202\"}],\"totalHits\":2}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/multi-search", exchange -> {
            byte[] body = "{\"results\":[{\"hits\":[{\"articleId\":11}],\"totalHits\":1}]}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();

        try (MeilisearchClient client = new MeilisearchClient(new MeilisearchConfig(
                true, baseUrl + "/", "secret-key", "euframe_",
                Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofSeconds(5), Duration.ofSeconds(5)))) {
            assertTrue(client.checkHealth());
            long taskUid = client.updateSynonyms("euframe_articles", Map.of("暮光闪闪", List.of("紫悦", "TS")));
            assertEquals(77L, taskUid);
            assertTrue(client.waitForTask(taskUid, Duration.ofSeconds(2)));
            assertEquals(88L, client.swapIndexes("euframe_articles", "euframe_articles_staging"));

            MeiliSearchResult single = client.search("euframe_articles",
                    MeiliSearchQuery.ofPage("紫悦", "articleType = \"VIDEO\"", null, 1, 20, List.of("articleId")));
            assertEquals(List.of(101L, 202L), single.extractLongIds("articleId"));
            assertEquals(2L, single.totalHits());

            List<MeiliSearchResult> federated = client.multiSearch(List.of(
                    MeiliFederatedQuery.ofFirstPage("euframe_articles", "天琴", null, 8, List.of("articleId"))));
            assertEquals(1, federated.size());
            assertEquals(List.of(11L), federated.getFirst().extractLongIds("articleId"));
        }
    }

    @Test
    void opensCircuitOnFailureKeepsCooldownAgainstBackgroundTaskReadsAndQuotesLiterals() {
        server.createContext("/indexes/euframe_articles/search", exchange -> {
            byte[] body = "{\"message\":\"internal error\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(503, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/tasks/1", exchange -> {
            byte[] body = "{\"uid\":1,\"status\":\"succeeded\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();

        try (MeilisearchClient client = new MeilisearchClient(new MeilisearchConfig(
                true, baseUrl, "", "euframe_",
                Duration.ofSeconds(1), Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofSeconds(10)))) {
            assertTrue(client.isAvailableForQuery());
            assertThrows(MeilisearchException.class, () -> client.search("euframe_articles",
                    MeiliSearchQuery.ofPage("test", null, null, 1, 10, List.of("articleId"))));
            assertTrue(client.isCircuitOpen());
            assertFalse(client.isAvailableForQuery());
            // 后台 /tasks 轮询返回 200 不得提前复位熔断冷却窗口
            assertTrue(client.waitForTask(1L, Duration.ofSeconds(1)));
            assertTrue(client.isCircuitOpen());
            // 健康检查恢复后方可显式复位熔断器
            assertEquals("\"Ren'Py \\\"2.0\\\"\"", MeilisearchClient.quoteFilterLiteral("Ren'Py \"2.0\""));
        }
    }
}
