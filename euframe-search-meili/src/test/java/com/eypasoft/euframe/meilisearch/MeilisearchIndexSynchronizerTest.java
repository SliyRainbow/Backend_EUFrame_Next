package com.eypasoft.euframe.meilisearch;

import com.eypasoft.euframe.meilisearch.MeilisearchIndexSyncSource.DirtyDocumentBatch;
import com.eypasoft.euframe.meilisearch.MeilisearchIndexSyncSource.FullScanBatch;
import com.eypasoft.euframe.meilisearch.MeilisearchIndexSynchronizer.ConflictExceptions;
import com.eypasoft.euframe.meilisearch.MeilisearchIndexSynchronizer.SynonymPayload;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MeilisearchIndexSynchronizerTest {
    private static final MeiliIndexSettings SETTINGS = new MeiliIndexSettings(
            List.of("title"),
            List.of("status"),
            List.of("createdAt"),
            List.of("words", "typo"),
            null
    );

    private HttpServer server;
    private String baseUrl;
    private MeilisearchClient client;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void tearDown() {
        if (client != null) client.close();
        if (server != null) server.stop(0);
    }

    @Test
    void rejectsConcurrentFullRebuildImmediatelyViaCasGuard() throws Exception {
        CountDownLatch enteredScan = new CountDownLatch(1);
        CountDownLatch allowFinish = new CountDownLatch(1);
        registerHappyMeiliEndpoints(0L, false);
        server.start();
        client = newClient();

        RecordingSource source = new RecordingSource() {
            @Override
            public FullScanBatch loadFullScanBatch(long cursor, int batchSize) {
                if (cursor == 0L) {
                    enteredScan.countDown();
                    awaitUnchecked(allowFinish);
                }
                return FullScanBatch.empty(cursor);
            }
        };
        MeilisearchIndexSynchronizer<Long> synchronizer = newSynchronizer(source, Duration.ofSeconds(5));

        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            Future<?> firstRebuild = executor.submit(() ->
                    synchronizer.synchronize(true, () -> SynonymPayload.of(1L, Map.of())));
            assertTrue(enteredScan.await(5, TimeUnit.SECONDS));

            IllegalStateException conflict = assertThrows(IllegalStateException.class, () ->
                    synchronizer.synchronize(true, () -> SynonymPayload.of(1L, Map.of())));
            assertEquals("rebuild_in_progress", conflict.getMessage());

            allowFinish.countDown();
            firstRebuild.get(5, TimeUnit.SECONDS);
        }
        assertTrue(synchronizer.isIndexReady());
    }

    @Test
    void throwsLockTimeoutWhenSyncLockIsHeldAndSkipsBackgroundPoll() throws Exception {
        CountDownLatch enteredScan = new CountDownLatch(1);
        CountDownLatch allowFinish = new CountDownLatch(1);
        AtomicInteger pollSupplierCalls = new AtomicInteger();
        registerHappyMeiliEndpoints(0L, false);
        server.start();
        client = newClient();

        RecordingSource source = new RecordingSource() {
            @Override
            public FullScanBatch loadFullScanBatch(long cursor, int batchSize) {
                if (cursor == 0L) {
                    enteredScan.countDown();
                    awaitUnchecked(allowFinish);
                }
                return FullScanBatch.empty(cursor);
            }
        };
        MeilisearchIndexSynchronizer<Long> synchronizer = newSynchronizer(source, Duration.ofMillis(120));

        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            Future<?> blockingSync = executor.submit(() ->
                    synchronizer.synchronize(false, () -> SynonymPayload.of(1L, Map.of())));
            assertTrue(enteredScan.await(5, TimeUnit.SECONDS));

            // 后台定时轮询应非阻塞直接跳过
            synchronizer.pollIncrementalSync(() -> {
                pollSupplierCalls.incrementAndGet();
                return SynonymPayload.of(1L, Map.of());
            });
            assertEquals(0, pollSupplierCalls.get());

            // 显式增量同步等待超时后抛出领域锁超时异常
            IllegalStateException timeout = assertThrows(IllegalStateException.class, () ->
                    synchronizer.synchronize(false, () -> SynonymPayload.of(1L, Map.of())));
            assertEquals("lock_timeout", timeout.getMessage());

            allowFinish.countDown();
            blockingSync.get(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void deletesStagingIndexInFinallyWhenAtomicSwapFailsAndAllowsRetry() {
        AtomicBoolean failSwap = new AtomicBoolean(true);
        List<String> deletedIndexes = new CopyOnWriteArrayList<>();
        List<Long> waitedTasks = new CopyOnWriteArrayList<>();
        AtomicLong taskSeq = new AtomicLong(100L);

        server.createContext("/indexes", exchange -> {
            String method = exchange.getRequestMethod();
            String path = exchange.getRequestURI().getPath();
            if ("DELETE".equals(method)) {
                String uid = path.substring("/indexes/".length());
                deletedIndexes.add(uid);
                respond(exchange, 202, "{\"taskUid\":" + taskSeq.incrementAndGet() + "}");
                return;
            }
            if ("GET".equals(method)) {
                respond(exchange, 404, "{\"code\":\"index_not_found\"}");
                return;
            }
            respond(exchange, 202, "{\"taskUid\":" + taskSeq.incrementAndGet() + "}");
        });
        server.createContext("/swap-indexes", exchange -> {
            if (failSwap.get()) {
                respond(exchange, 500, "{\"message\":\"swap failed\"}");
                return;
            }
            respond(exchange, 202, "{\"taskUid\":" + taskSeq.incrementAndGet() + "}");
        });
        server.createContext("/tasks/", exchange -> {
            long uid = Long.parseLong(exchange.getRequestURI().getPath().substring("/tasks/".length()));
            waitedTasks.add(uid);
            respond(exchange, 200, "{\"uid\":" + uid + ",\"status\":\"succeeded\"}");
        });
        server.start();
        client = newClient();

        RecordingSource source = new RecordingSource();
        MeilisearchIndexSynchronizer<Long> synchronizer = newSynchronizer(source, Duration.ofSeconds(5));

        assertThrows(MeilisearchException.class, () ->
                synchronizer.synchronize(true, () -> SynonymPayload.of(1L, Map.of("a", List.of("b")))));
        assertFalse(synchronizer.isIndexReady());
        assertEquals(1, deletedIndexes.size());
        assertTrue(deletedIndexes.getFirst().startsWith("test_items_rebuild_"));
        assertTrue(waitedTasks.contains(taskSeq.get()));

        // fullRebuildInProgress 必须在失败后复位，允许后续重试成功
        failSwap.set(false);
        synchronizer.synchronize(true, () -> SynonymPayload.of(2L, Map.of("a", List.of("b"))));
        assertTrue(synchronizer.isIndexReady());
        assertEquals(2, deletedIndexes.size());
    }

    @Test
    void performsInitialBootstrapScanThenSkipsUnchangedSettingsAndSynonyms() {
        AtomicInteger settingsCalls = new AtomicInteger();
        AtomicInteger synonymCalls = new AtomicInteger();
        AtomicInteger upsertCalls = new AtomicInteger();
        AtomicLong docCount = new AtomicLong(0L);
        AtomicLong taskSeq = new AtomicLong(1L);

        server.createContext("/indexes", exchange -> {
            String method = exchange.getRequestMethod();
            String path = exchange.getRequestURI().getPath();
            if ("GET".equals(method) && path.endsWith("/stats")) {
                respond(exchange, 200, "{\"numberOfDocuments\":" + docCount.get() + "}");
                return;
            }
            if ("GET".equals(method)) {
                respond(exchange, 404, "{\"code\":\"index_not_found\"}");
                return;
            }
            if ("PATCH".equals(method) && path.endsWith("/settings")) {
                settingsCalls.incrementAndGet();
            } else if ("PUT".equals(method) && path.endsWith("/settings/synonyms")) {
                synonymCalls.incrementAndGet();
            } else if ("POST".equals(method) && path.endsWith("/documents")) {
                upsertCalls.incrementAndGet();
                docCount.incrementAndGet();
            }
            respond(exchange, 202, "{\"taskUid\":" + taskSeq.incrementAndGet() + "}");
        });
        server.createContext("/tasks/", exchange ->
                respond(exchange, 200, "{\"status\":\"succeeded\"}"));
        server.start();
        client = newClient();

        RecordingSource source = new RecordingSource() {
            @Override
            public long currentMaxDirtyRevision() {
                return 42L;
            }

            @Override
            public FullScanBatch loadFullScanBatch(long cursor, int batchSize) {
                if (cursor == 0L) {
                    return new FullScanBatch(List.of(Map.of("docId", "d1"), Map.of("docId", "d2")), 10L);
                }
                if (cursor == 10L) {
                    return new FullScanBatch(List.of(Map.of("docId", "d3")), 20L);
                }
                return FullScanBatch.empty(cursor);
            }
        };
        MeilisearchIndexSynchronizer<Long> synchronizer = newSynchronizer(source, Duration.ofSeconds(5));

        Map<String, List<String>> synonyms = Map.of("alpha", List.of("beta"));
        synchronizer.synchronize(false, () -> new SynonymPayload(7L, synonyms, true));

        assertTrue(synchronizer.isIndexReady());
        assertEquals(1, settingsCalls.get());
        assertEquals(1, synonymCalls.get());
        assertEquals(2, upsertCalls.get());
        assertEquals(List.of(42L), source.purgedRevisions);
        assertEquals(1, source.synonymsSyncedCount.get());
        assertEquals(1, source.syncCompletedCount.get());

        // 第二次增量同步：设置与同义词均未变化时跳过下发，也不再触发全量冷启动扫描
        synchronizer.synchronize(false, () -> SynonymPayload.of(7L, synonyms));
        assertEquals(1, settingsCalls.get());
        assertEquals(1, synonymCalls.get());
        assertEquals(2, upsertCalls.get());
        assertEquals(2, source.syncCompletedCount.get());
    }

    @Test
    void acknowledgesDirtyBatchOnlyAfterMeilisearchTasksSucceed() {
        List<String> timeline = new CopyOnWriteArrayList<>();
        AtomicBoolean failDeleteTask = new AtomicBoolean(true);
        AtomicLong taskSeq = new AtomicLong(10L);
        AtomicLong deleteTaskId = new AtomicLong(-1L);

        server.createContext("/indexes", exchange -> {
            String method = exchange.getRequestMethod();
            String path = exchange.getRequestURI().getPath();
            if ("GET".equals(method) && path.endsWith("/stats")) {
                respond(exchange, 200, "{\"numberOfDocuments\":5}");
                return;
            }
            if ("GET".equals(method)) {
                respond(exchange, 200, "{\"primaryKey\":\"docId\"}");
                return;
            }
            long uid = taskSeq.incrementAndGet();
            if ("POST".equals(method) && path.endsWith("/documents")) {
                timeline.add("upsert:" + uid);
            } else if ("POST".equals(method) && path.endsWith("/documents/delete-batch")) {
                deleteTaskId.set(uid);
                timeline.add("delete:" + uid);
            }
            respond(exchange, 202, "{\"taskUid\":" + uid + "}");
        });
        server.createContext("/tasks/", exchange -> {
            long uid = Long.parseLong(exchange.getRequestURI().getPath().substring("/tasks/".length()));
            if (uid == deleteTaskId.get() && failDeleteTask.get()) {
                timeline.add("task_failed:" + uid);
                respond(exchange, 200, "{\"uid\":" + uid + ",\"status\":\"failed\",\"error\":{\"message\":\"boom\"}}");
                return;
            }
            timeline.add("task_succeeded:" + uid);
            respond(exchange, 200, "{\"uid\":" + uid + ",\"status\":\"succeeded\"}");
        });
        server.start();
        client = newClient();

        AtomicBoolean hasPendingDirty = new AtomicBoolean(true);
        RecordingSource source = new RecordingSource() {
            @Override
            public List<Long> claimDirtyBatch(int batchSize) {
                return hasPendingDirty.get() ? List.of(101L, 102L) : List.of();
            }

            @Override
            public DirtyDocumentBatch loadDirtyDocuments(List<Long> claimed) {
                return new DirtyDocumentBatch(List.of(Map.of("docId", "101")), List.of("102"));
            }

            @Override
            public void acknowledgeDirtyBatch(List<Long> claimed) {
                timeline.add("ack:" + claimed);
                hasPendingDirty.set(false);
                super.acknowledgeDirtyBatch(claimed);
            }
        };
        MeilisearchIndexSynchronizer<Long> synchronizer = newSynchronizer(source, Duration.ofSeconds(5));

        // 删除任务失败时绝对不得确认脏队列
        assertThrows(MeilisearchException.class, () ->
                synchronizer.synchronize(false, () -> SynonymPayload.of(1L, Map.of())));
        assertTrue(source.acknowledgedBatches.isEmpty());
        assertTrue(hasPendingDirty.get());

        // 任务恢复成功后，必须先等 upsert 和 delete 任务均 succeeded，再调用 acknowledgeDirtyBatch
        timeline.clear();
        failDeleteTask.set(false);
        synchronizer.synchronize(false, () -> SynonymPayload.of(1L, Map.of()));

        assertEquals(1, source.acknowledgedBatches.size());
        assertEquals(List.of(101L, 102L), source.acknowledgedBatches.getFirst());
        int ackIndex = timeline.indexOf("ack:[101, 102]");
        assertTrue(ackIndex > 0);
        long succeededBeforeAck = timeline.subList(0, ackIndex).stream()
                .filter(event -> event.startsWith("task_succeeded:"))
                .count();
        assertEquals(2L, succeededBeforeAck);
    }

    private MeilisearchClient newClient() {
        return new MeilisearchClient(new MeilisearchConfig(
                true, baseUrl, "test-key", "test_",
                Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofSeconds(5), Duration.ofSeconds(5)));
    }

    private MeilisearchIndexSynchronizer<Long> newSynchronizer(
            MeilisearchIndexSyncSource<Long> source,
            Duration lockTimeout
    ) {
        return new MeilisearchIndexSynchronizer<>(
                client,
                new MeilisearchIndexSynchronizer.Config(
                        "items",
                        "docId",
                        SETTINGS,
                        50,
                        Duration.ofSeconds(5),
                        lockTimeout,
                        new ConflictExceptions(
                                () -> new IllegalStateException("rebuild_in_progress"),
                                () -> new IllegalStateException("lock_timeout"),
                                () -> new IllegalStateException("lock_interrupted")
                        )
                ),
                source
        );
    }

    private void registerHappyMeiliEndpoints(long docCount, boolean failSwap) {
        AtomicLong taskSeq = new AtomicLong(1L);
        server.createContext("/indexes", exchange -> {
            String method = exchange.getRequestMethod();
            String path = exchange.getRequestURI().getPath();
            if ("GET".equals(method) && path.endsWith("/stats")) {
                respond(exchange, 200, "{\"numberOfDocuments\":" + docCount + "}");
                return;
            }
            if ("GET".equals(method)) {
                respond(exchange, 404, "{\"code\":\"index_not_found\"}");
                return;
            }
            respond(exchange, 202, "{\"taskUid\":" + taskSeq.incrementAndGet() + "}");
        });
        server.createContext("/swap-indexes", exchange -> {
            if (failSwap) {
                respond(exchange, 500, "{\"message\":\"swap error\"}");
                return;
            }
            respond(exchange, 202, "{\"taskUid\":" + taskSeq.incrementAndGet() + "}");
        });
        server.createContext("/tasks/", exchange ->
                respond(exchange, 200, "{\"status\":\"succeeded\"}"));
    }

    private static void awaitUnchecked(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new AssertionError("Latch timed out");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(interrupted);
        }
    }

    private static void respond(HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private static class RecordingSource implements MeilisearchIndexSyncSource<Long> {
        final List<Long> purgedRevisions = new ArrayList<>();
        final List<List<Long>> acknowledgedBatches = new ArrayList<>();
        final AtomicInteger synonymsSyncedCount = new AtomicInteger();
        final AtomicInteger syncCompletedCount = new AtomicInteger();

        @Override
        public long currentMaxDirtyRevision() {
            return 0L;
        }

        @Override
        public void purgeDirtyUpTo(long maxRevisionSeq) {
            purgedRevisions.add(maxRevisionSeq);
        }

        @Override
        public FullScanBatch loadFullScanBatch(long cursor, int batchSize) {
            return FullScanBatch.empty(cursor);
        }

        @Override
        public List<Long> claimDirtyBatch(int batchSize) {
            return List.of();
        }

        @Override
        public DirtyDocumentBatch loadDirtyDocuments(List<Long> claimed) {
            return new DirtyDocumentBatch(List.of(), List.of());
        }

        @Override
        public void acknowledgeDirtyBatch(List<Long> claimed) {
            acknowledgedBatches.add(List.copyOf(claimed));
        }

        @Override
        public void onSynonymsSynced() {
            synonymsSyncedCount.incrementAndGet();
        }

        @Override
        public void onSyncCompleted() {
            syncCompletedCount.incrementAndGet();
        }
    }
}
