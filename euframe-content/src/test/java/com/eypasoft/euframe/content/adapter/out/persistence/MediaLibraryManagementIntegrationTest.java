package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.command.MediaAssetManagementService;
import com.eypasoft.euframe.content.application.port.out.MediaAssetManagementPort;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import javax.sql.DataSource;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MediaLibraryManagementIntegrationTest {
    private static final long OWNER = 9_940_001L;
    private static final long ASSET = 9_940_101L;
    private static final long ARTICLE = 9_940_201L;
    private JdbcTemplate jdbc;
    private TransactionTemplate transaction;
    private JdbcMediaAssetManagementAdapter adapter;
    private MediaAssetManagementService service;

    @BeforeEach
    void setUp() {
        var source = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(source);
        transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
        adapter = new JdbcMediaAssetManagementAdapter(new NamedParameterJdbcTemplate(source));
        service = new MediaAssetManagementService(adapter);
        cleanup();
        jdbc.update("""
                INSERT INTO identity.user_account(id, username, password, role, status, created_at, updated_at)
                VALUES (?, 'media-library-test', 'test', 'USER', 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """, OWNER);
        jdbc.update("""
                INSERT INTO content.media_asset(id, owner_id, storage_location_code, bucket_name, storage_key,
                    original_filename, media_kind, mime_type, byte_size, status)
                VALUES (?, ?, 'local', '', 'media-library-test.mp4', '原始视频.mp4', 'VIDEO', 'video/mp4', 123, 'READY')
                """, ASSET, OWNER);
        jdbc.update("""
                INSERT INTO content.article(id, author_id, article_type, status, title, published_at)
                VALUES (?, ?, 'VIDEO', 'PUBLISHED', 'library-test', CURRENT_TIMESTAMP)
                """, ARTICLE, OWNER);
    }

    @AfterEach
    void cleanup() {
        if (jdbc == null) return;
        jdbc.update("UPDATE identity.user_account SET avatar = NULL WHERE id = ?", OWNER);
        jdbc.update("DELETE FROM theme.user_theme WHERE user_id = ?", OWNER);
        jdbc.update("DELETE FROM content.article WHERE id = ?", ARTICLE);
        jdbc.update("DELETE FROM content.media_asset WHERE owner_id = ?", OWNER);
        jdbc.update("DELETE FROM identity.user_account WHERE id = ?", OWNER);
    }

    @Test
    void renamePreservesObjectIdentityAndRejectsOtherOwnersOrUnsafeNames() {
        transaction.executeWithoutResult(tx -> service.rename(OWNER, ASSET, " 新标题.mp4 "));
        assertEquals("新标题.mp4", jdbc.queryForObject("SELECT original_filename FROM content.media_asset WHERE id = ?", String.class, ASSET));
        assertEquals("media-library-test.mp4", jdbc.queryForObject("SELECT storage_key FROM content.media_asset WHERE id = ?", String.class, ASSET));
        assertEquals(404, assertThrows(BusinessException.class, () -> service.rename(OWNER + 1, ASSET, "他人的.mp4")).getStatus());
        for (String name : List.of("../wrong.mp4", "bad\r\n.mp4", "script.html", " ", "a".repeat(256) + ".mp4")) {
            assertThrows(BusinessException.class, () -> service.rename(OWNER, ASSET, name));
        }
    }

    @Test
    void deletionIsIdempotentAndDurableAndCannotBeReferencedAgain() {
        transaction.executeWithoutResult(tx -> service.delete(OWNER, ASSET));
        transaction.executeWithoutResult(tx -> service.delete(OWNER, ASSET));
        assertEquals("DELETED", jdbc.queryForObject("SELECT status FROM content.media_asset WHERE id = ?", String.class, ASSET));
        assertEquals(1, adapter.pending(20).stream().filter(row -> row.assetId() == ASSET).count());
        assertThrows(DataIntegrityViolationException.class, this::reference);
        adapter.retry(ASSET);
        assertFalse(adapter.pending(20).stream().anyMatch(row -> row.assetId() == ASSET));
        assertEquals(1, jdbc.queryForObject("SELECT attempts FROM content.media_asset_deletion WHERE asset_id = ?", Integer.class, ASSET));
        adapter.complete(ASSET);
        assertTrue(jdbc.queryForObject("SELECT completed_at IS NOT NULL FROM content.media_asset_deletion WHERE asset_id = ?", Boolean.class, ASSET));
    }

    @Test
    void protectsLiveReferencesAndAvatarsButAllowsUnusedPublicUploads() {
        reference();
        assertEquals(409, assertThrows(BusinessException.class, () -> service.delete(OWNER, ASSET)).getStatus());
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("UPDATE content.media_asset SET status = 'DELETED' WHERE id = ?", ASSET));
        jdbc.update("DELETE FROM content.article_asset WHERE article_id = ?", ARTICLE);
        jdbc.update("UPDATE content.media_asset SET publicly_readable = true WHERE id = ?", ASSET);
        jdbc.update("UPDATE identity.user_account SET avatar = ? WHERE id = ?", "/api/v1/media/" + ASSET + "/content", OWNER);
        assertEquals(409, assertThrows(BusinessException.class, () -> service.delete(OWNER, ASSET)).getStatus());
        service.rename(OWNER, ASSET, "仍可重命名.mp4");
        jdbc.update("UPDATE identity.user_account SET avatar = NULL WHERE id = ?", OWNER);
        transaction.executeWithoutResult(tx -> service.delete(OWNER, ASSET));
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("UPDATE identity.user_account SET avatar = ? WHERE id = ?",
                "/api/v1/media/" + ASSET + "/content", OWNER));
    }

    @Test
    void privateThemeImagesCannotBeDeletedUntilTheThemeStopsUsingThem() {
        jdbc.update("INSERT INTO theme.user_theme(user_id, schema_version, settings) VALUES (?, 1, ?::jsonb)", OWNER,
                "{\"background\":{\"image\":\"/api/v1/media/" + ASSET + "/content\"}}");
        assertTrue(adapter.isInUse(ASSET));
        assertThrows(BusinessException.class, () -> service.delete(OWNER, ASSET));
        jdbc.update("UPDATE theme.user_theme SET settings = '{}'::jsonb WHERE user_id = ?", OWNER);
        assertFalse(adapter.isInUse(ASSET));
        transaction.executeWithoutResult(tx -> service.delete(OWNER, ASSET));
    }

    @Test
    void revisionReferencesArePrivateIndexedAndRemovedWithTheRevision() {
        jdbc.update("""
                INSERT INTO content.article_revision(article_id, status, content) VALUES (?, 'DRAFT', ?::jsonb)
                """, ARTICLE, "{\"coverAssetId\":null,\"content\":{\"episodes\":[{\"videoAssetId\":" + ASSET + "}]}}");
        assertEquals(List.of(ASSET), jdbc.queryForList("SELECT asset_id FROM content.article_revision_media WHERE article_id = ?", Long.class, ARTICLE));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM content.article_media WHERE asset_id = ?", Integer.class, ASSET));
        assertThrows(BusinessException.class, () -> service.delete(OWNER, ASSET));
        jdbc.update("UPDATE content.article_revision SET content = ?::jsonb WHERE article_id = ?",
                "{\"content\":{\"chapters\":[{\"bodyHtml\":\"<img src=\\\"/api/v1/media/" + ASSET + "/content\\\">\"}]}}", ARTICLE);
        assertTrue(adapter.isInUse(ASSET));
        jdbc.update("DELETE FROM content.article_revision WHERE article_id = ?", ARTICLE);
        transaction.executeWithoutResult(tx -> service.delete(OWNER, ASSET));
    }

    @Test
    void concurrentReferenceCannotCommitAfterDeletion() throws Exception {
        var locked = new CountDownLatch(1);
        var commit = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var deletion = executor.submit(() -> transaction.executeWithoutResult(tx -> {
                service.delete(OWNER, ASSET);
                locked.countDown();
                try { assertTrue(commit.await(5, TimeUnit.SECONDS)); }
                catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(error);
                }
            }));
            assertTrue(locked.await(5, TimeUnit.SECONDS));
            var insertion = executor.submit(() -> assertThrows(DataIntegrityViolationException.class, this::reference));
            commit.countDown();
            deletion.get(5, TimeUnit.SECONDS);
            insertion.get(5, TimeUnit.SECONDS);
        }
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM content.article_media WHERE asset_id = ?", Integer.class, ASSET));
    }

    @Test
    void batchDeleteDeletesUnusedAssetsAndIsolatesInUseProcessingUploadingAndMissingAssets() {
        var txManager = new DataSourceTransactionManager(PostgresIntegrationDatabase.dataSource());
        var txService = new MediaAssetManagementService(adapter, txManager);
        long unused = ASSET + 1;
        long processing = ASSET + 2;
        long uploading = ASSET + 3;
        long missing = ASSET + 99;
        insertAsset(unused, OWNER, "READY");
        insertAsset(processing, OWNER, "PROCESSING");
        insertAsset(uploading, OWNER, "UPLOADING");
        reference();

        var result = txService.batchDelete(OWNER, List.of(unused, ASSET, processing, uploading, missing));

        assertEquals(List.of(Long.toString(unused)), result.succeeded());
        assertEquals(4, result.failed().size());
        assertEquals(409, result.failed().get(0).status());
        assertEquals(409, result.failed().get(1).status());
        assertEquals(409, result.failed().get(2).status());
        assertEquals(404, result.failed().get(3).status());
        assertEquals("DELETED", jdbc.queryForObject("SELECT status FROM content.media_asset WHERE id = ?", String.class, unused));
        assertEquals("READY", jdbc.queryForObject("SELECT status FROM content.media_asset WHERE id = ?", String.class, ASSET));
        assertEquals("PROCESSING", jdbc.queryForObject("SELECT status FROM content.media_asset WHERE id = ?", String.class, processing));
        assertEquals("UPLOADING", jdbc.queryForObject("SELECT status FROM content.media_asset WHERE id = ?", String.class, uploading));

        List<Long> tooMany = java.util.stream.LongStream.rangeClosed(1, 51).boxed().toList();
        assertEquals(400, assertThrows(BusinessException.class, () -> txService.batchDelete(OWNER, tooMany)).getStatus());
    }

    @Test
    void fiftyItemMediaBatchDeleteAdvancesCacheRevisionsOnceAndStaysWithinSqlBudget() {
        AtomicInteger sqlCount = new AtomicInteger();
        DataSource counting = countingDataSource(PostgresIntegrationDatabase.dataSource(), sqlCount);
        var countingAdapter = new JdbcMediaAssetManagementAdapter(new NamedParameterJdbcTemplate(counting));
        var txService = new MediaAssetManagementService(countingAdapter, new DataSourceTransactionManager(counting));

        List<Long> assetIds = new ArrayList<>(50);
        for (int i = 0; i < 50; i++) {
            long id = ASSET + 10 + i;
            insertAsset(id, OWNER, "READY");
            assetIds.add(id);
        }

        long articleRevBefore = cacheRevision("content-article");
        long feedRevBefore = cacheRevision("content-feed");
        sqlCount.set(0);
        long start = System.nanoTime();
        var result = txService.batchDelete(OWNER, assetIds);
        long elapsedMs = (System.nanoTime() - start) / 1_000_000L;
        int executedSql = sqlCount.get();

        assertEquals(50, result.succeeded().size());
        assertEquals(List.of(), result.failed());
        assertTrue(executedSql <= 4, "Expected <= 4 SQL statements for media batch delete, got " + executedSql);
        assertEquals(1L, cacheRevision("content-article") - articleRevBefore);
        assertEquals(1L, cacheRevision("content-feed") - feedRevBefore);
        assertEquals(50, jdbc.queryForObject(
                "SELECT COUNT(*) FROM content.media_asset WHERE id >= ? AND id < ? AND status = 'DELETED'",
                Integer.class, ASSET + 10, ASSET + 60));
        assertEquals(50, jdbc.queryForObject(
                "SELECT COUNT(*) FROM content.media_asset_deletion WHERE asset_id >= ? AND asset_id < ?",
                Integer.class, ASSET + 10, ASSET + 60));

        // Already deleted assets succeed idempotently in batchDelete
        var repeatResult = txService.batchDelete(OWNER, List.of(assetIds.getFirst(), assetIds.getLast()));
        assertEquals(List.of(Long.toString(assetIds.getFirst()), Long.toString(assetIds.getLast())), repeatResult.succeeded());
        assertEquals(List.of(), repeatResult.failed());
    }

    @Test
    void overlappingBatchDeletesWithReversedIdOrderAvoidDeadlocksAndStillBlockConcurrentReferences() throws Exception {
        var txManager = new DataSourceTransactionManager(PostgresIntegrationDatabase.dataSource());
        var txService = new MediaAssetManagementService(adapter, txManager);
        List<Long> forward = new ArrayList<>(10);
        for (int i = 0; i < 10; i++) {
            long id = ASSET + 100 + i;
            insertAsset(id, OWNER, "READY");
            forward.add(id);
        }
        List<Long> reversed = new ArrayList<>(forward);
        Collections.reverse(reversed);

        var startGate = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> {
                await(startGate);
                return txService.batchDelete(OWNER, forward);
            });
            var second = executor.submit(() -> {
                await(startGate);
                return txService.batchDelete(OWNER, reversed);
            });
            startGate.countDown();
            var firstResult = first.get(10, TimeUnit.SECONDS);
            var secondResult = second.get(10, TimeUnit.SECONDS);
            assertEquals(10, firstResult.succeeded().size());
            assertEquals(List.of(), firstResult.failed());
            assertEquals(10, secondResult.succeeded().size());
            assertEquals(List.of(), secondResult.failed());
        }

        // Verify lockOwnedBatch FOR UPDATE still serializes with concurrent guard_live_media_reference
        var locked = new CountDownLatch(1);
        var commit = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var deletion = executor.submit(() -> transaction.executeWithoutResult(tx -> {
                assertEquals(1, adapter.lockOwnedBatch(OWNER, List.of(ASSET)).size());
                assertTrue(adapter.findInUseBatch(List.of(ASSET)).isEmpty());
                adapter.deleteBatch(List.of(ASSET));
                locked.countDown();
                await(commit);
            }));
            assertTrue(locked.await(5, TimeUnit.SECONDS));
            var insertion = executor.submit(() -> assertThrows(DataIntegrityViolationException.class, this::reference));
            commit.countDown();
            deletion.get(5, TimeUnit.SECONDS);
            insertion.get(5, TimeUnit.SECONDS);
        }
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM content.article_media WHERE asset_id = ?", Integer.class, ASSET));
    }

    @Test
    void batchDeleteFallsBackToPerItemIsolationWhenBatchUpdateHitsDataIntegrityViolation() {
        var txManager = new DataSourceTransactionManager(PostgresIntegrationDatabase.dataSource());
        long unused = ASSET + 200;
        insertAsset(unused, OWNER, "READY");
        reference();

        MediaAssetManagementPort conflictSimulatingPort = new MediaAssetManagementPort() {
            @Override
            public Optional<OwnedAsset> lockOwned(long ownerId, long assetId) {
                return adapter.lockOwned(ownerId, assetId);
            }

            @Override
            public Map<Long, OwnedAsset> lockOwnedBatch(long ownerId, Collection<Long> assetIds) {
                return adapter.lockOwnedBatch(ownerId, assetIds);
            }

            @Override
            public boolean isInUse(long assetId) {
                return adapter.isInUse(assetId);
            }

            @Override
            public Set<Long> findInUseBatch(Collection<Long> assetIds) {
                // Simulate a rare race where in-use check missed a concurrent reference before deleteBatch
                return Set.of();
            }

            @Override
            public void rename(long assetId, String filename) {
                adapter.rename(assetId, filename);
            }

            @Override
            public void delete(long assetId) {
                adapter.delete(assetId);
            }

            @Override
            public void deleteBatch(Collection<Long> assetIds) {
                adapter.deleteBatch(assetIds);
            }
        };

        var fallbackService = new MediaAssetManagementService(conflictSimulatingPort, txManager);
        var result = fallbackService.batchDelete(OWNER, List.of(unused, ASSET));

        assertEquals(List.of(Long.toString(unused)), result.succeeded());
        assertEquals(1, result.failed().size());
        assertEquals(Long.toString(ASSET), result.failed().getFirst().id());
        assertEquals(409, result.failed().getFirst().status());
        assertEquals("DELETED", jdbc.queryForObject("SELECT status FROM content.media_asset WHERE id = ?", String.class, unused));
        assertEquals("READY", jdbc.queryForObject("SELECT status FROM content.media_asset WHERE id = ?", String.class, ASSET));
    }

    private long cacheRevision(String cacheName) {
        return jdbc.queryForObject("SELECT revision FROM system.cache_revision WHERE cache_name = ?", Long.class, cacheName);
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(5, TimeUnit.SECONDS));
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(error);
        }
    }

    private static DataSource countingDataSource(DataSource delegate, AtomicInteger counter) {
        return (DataSource) Proxy.newProxyInstance(
                DataSource.class.getClassLoader(),
                new Class<?>[]{DataSource.class},
                (proxy, method, args) -> {
                    Object result = method.invoke(delegate, args);
                    if (result instanceof Connection conn) {
                        return wrapConnection(conn, counter);
                    }
                    return result;
                }
        );
    }

    private static Connection wrapConnection(Connection delegate, AtomicInteger counter) {
        return (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                (proxy, method, args) -> {
                    Object result = method.invoke(delegate, args);
                    if (result instanceof PreparedStatement ps) {
                        return wrapStatement(ps, PreparedStatement.class, counter);
                    }
                    if (result instanceof Statement st) {
                        return wrapStatement(st, Statement.class, counter);
                    }
                    return result;
                }
        );
    }

    private static Object wrapStatement(Statement delegate, Class<?> iface, AtomicInteger counter) {
        return Proxy.newProxyInstance(
                iface.getClassLoader(),
                new Class<?>[]{iface},
                (proxy, method, args) -> {
                    if (method.getName().startsWith("execute")) {
                        counter.incrementAndGet();
                    }
                    return method.invoke(delegate, args);
                }
        );
    }

    private void insertAsset(long assetId, long ownerId, String status) {
        jdbc.update("""
                INSERT INTO content.media_asset(id, owner_id, storage_location_code, bucket_name, storage_key,
                    original_filename, media_kind, mime_type, byte_size, status)
                VALUES (?, ?, 'local', '', ?, 'batch.mp4', 'VIDEO', 'video/mp4', 123, ?)
                """, assetId, ownerId, "media-library-batch-" + assetId + ".mp4", status);
    }

    private void reference() {
        jdbc.update("INSERT INTO content.article_asset(article_id, asset_id, asset_role, position) VALUES (?, ?, 'DOWNLOAD', 0)", ARTICLE, ASSET);
    }
}
