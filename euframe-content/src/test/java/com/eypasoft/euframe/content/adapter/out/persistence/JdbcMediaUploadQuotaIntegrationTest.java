package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.port.out.MediaUploadSessionPort;
import com.eypasoft.euframe.content.application.port.out.MediaUploadWorkPort;
import com.eypasoft.euframe.content.api.model.MediaKind;
import com.eypasoft.euframe.content.domain.model.MediaUploadStatus;
import com.eypasoft.euframe.objectstorage.InitiatedUpload;
import com.eypasoft.euframe.objectstorage.StorageConstraints;
import com.eypasoft.euframe.objectstorage.StoredPart;
import com.eypasoft.euframe.objectstorage.UploadStrategy;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JdbcMediaUploadQuotaIntegrationTest {

    private static final long USER_ID = 9_700_001L;
    private static final long OTHER_USER_ID = 9_700_002L;
    private static final long DAILY_LIMIT = 20L * 1024 * 1024 * 1024;

    private JdbcTemplate jdbc;
    private MediaUploadSessionPort uploads;
    private MediaUploadWorkPort work;
    private TransactionTemplate transactions;

    @BeforeEach
    void setUp() {
        var dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        var named = new NamedParameterJdbcTemplate(dataSource);
        var manager = new DataSourceTransactionManager(dataSource);
        uploads = proxy(new JdbcMediaUploadSessionAdapter(named, JsonMapper.builder().build()), manager, MediaUploadSessionPort.class);
        work = proxy(new JdbcMediaUploadWorkAdapter(named, uploads), manager, MediaUploadWorkPort.class);
        transactions = new TransactionTemplate(manager);
        cleanup();
        jdbc.update("""
                INSERT INTO identity.user_account (
                    id, created_at, updated_at, username, password, role, status, version, token_version
                ) VALUES
                    (?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, ?, 'integration-test', 'USER', 1, 0, 0),
                    (?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, ?, 'integration-test', 'USER', 1, 0, 0)
                """, USER_ID, "__media_quota_integration__",
                OTHER_USER_ID, "__media_quota_integration_other__");
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void atomicallyAllowsOnlyOneConcurrentActiveSession() throws Exception {
        var limits = new MediaUploadSessionPort.UploadLimits(1, DAILY_LIMIT);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> createConcurrently(ready, start, limits));
            var second = executor.submit(() -> createConcurrently(ready, start, limits));
            ready.await();
            start.countDown();

            int successful = (first.get() ? 1 : 0) + (second.get() ? 1 : 0);
            assertEquals(1, successful);
        }
        assertEquals(1, jdbc.queryForObject(
                "SELECT count(*) FROM content.media_upload_session WHERE owner_id = ?",
                Integer.class, USER_ID));
    }

    @Test
    void expiresAllTimedOutActiveSessionsBeforeApplyingQuota() {
        var limits = new MediaUploadSessionPort.UploadLimits(1, DAILY_LIMIT);
        UUID expired = UUID.randomUUID();
        insertExpiredSession(expired, "UPLOADING", 4096);

        var created = uploads.create(newSession(UUID.randomUUID(), null, 1024), limits);

        assertEquals(MediaUploadStatus.CREATED, created.session().status());
        assertEquals("EXPIRED", jdbc.queryForObject(
                "SELECT status FROM content.media_upload_session WHERE session_id = ?", String.class, expired));
    }

    @Test
    void failedExpiredAndAbortedReservationsDoNotConsumeDailyQuota() {
        var limits = new MediaUploadSessionPort.UploadLimits(5, 1024);
        insertTerminalSession(UUID.randomUUID(), "FAILED", 1024);
        insertTerminalSession(UUID.randomUUID(), "EXPIRED", 1024);
        UUID abortedId = UUID.randomUUID();
        var aborted = uploads.create(newSession(abortedId, null, 1024), limits);
        work.requestCleanup(aborted.sessionId(), USER_ID, true, "USER_ABORTED");

        var replacement = uploads.create(newSession(UUID.randomUUID(), null, 1024), limits);

        assertEquals(MediaUploadStatus.CREATED, replacement.session().status());
    }

    @Test
    void replaysMatchingIdempotencyKeyAndRejectsConflictingPayload() {
        UUID key = UUID.randomUUID();
        var first = uploads.create(newSession(UUID.randomUUID(), key, 1024), limits());
        var replay = uploads.create(newSession(UUID.randomUUID(), key, 1024), limits());

        assertEquals(first.sessionId(), replay.sessionId());
        assertTrue(replay.replayed());
        BusinessException conflict = assertThrows(BusinessException.class,
                () -> uploads.create(newSession(UUID.randomUUID(), key, 2048), limits()));
        assertEquals(409, conflict.getStatus());
        assertEquals(1, jdbc.queryForObject(
                "SELECT count(*) FROM content.media_upload_session WHERE owner_id = ? AND idempotency_key = ?",
                Integer.class, USER_ID, key));
    }

    @Test
    void upsertsAndReplacesRecordedPartsInPartNumberOrder() {
        UUID id = UUID.randomUUID();
        uploads.create(newSession(id, UUID.randomUUID(), 10), limits());
        var initiated = new InitiatedUpload("provider-upload-1", new StorageConstraints.PartLayout(4, 3));
        uploads.markUploading(id, USER_ID, UploadStrategy.DIRECT_MULTIPART, initiated);

        uploads.recordPart(id, USER_ID, new StoredPart(2, 4, "etag-2", null));
        uploads.recordPart(id, USER_ID, new StoredPart(1, 4, "etag-old", null));
        uploads.recordPart(id, USER_ID, new StoredPart(1, 4, "etag-1", null));

        assertEquals(List.of(1, 2), uploads.listRecordedParts(id, USER_ID).stream()
                .map(StoredPart::partNumber).toList());
        assertEquals("etag-1", uploads.listRecordedParts(id, USER_ID).getFirst().etag());

        uploads.replaceParts(id, USER_ID, List.of(
                new StoredPart(3, 2, "etag-3", null),
                new StoredPart(1, 4, "etag-new-1", null)));
        assertEquals(List.of(1, 3), uploads.listRecordedParts(id, USER_ID).stream()
                .map(StoredPart::partNumber).toList());
    }

    @Test
    void isolatesOwnersAndMakesAbortIdempotent() {
        UUID id = UUID.randomUUID();
        uploads.create(newSession(id, UUID.randomUUID(), 1024), limits());

        BusinessException hidden = assertThrows(BusinessException.class,
                () -> uploads.get(id, OTHER_USER_ID));
        assertEquals(404, hidden.getStatus());

        work.requestCleanup(id, USER_ID, true, "USER_ABORTED");
        var first = uploads.get(id, USER_ID);
        work.requestCleanup(id, USER_ID, true, "USER_ABORTED");
        var replay = uploads.get(id, USER_ID);
        assertEquals(MediaUploadStatus.ABORTED, first.status());
        assertEquals(first.abortedAt(), replay.abortedAt());
        assertNotNull(first.abortedAt());
    }

    @Test
    void completesClaimedSessionIdempotently() {
        UUID id = UUID.randomUUID();
        uploads.create(newSession(id, UUID.randomUUID(), 10), limits());
        uploads.markUploading(id, USER_ID, UploadStrategy.PROXY_MULTIPART,
                new InitiatedUpload("provider-upload-2", new StorageConstraints.PartLayout(10, 1)));
        uploads.recordPart(id, USER_ID, new StoredPart(1, 10, "etag", null));
        var claim = work.beginCompletion(id, USER_ID).orElseThrow();
        var stored = new MediaUploadSessionPort.StoredMediaObject(
                "object-" + id, "video/mp4", 10, "a".repeat(64), null, null, 100L, Map.of());

        long first = work.registerAsset(claim, stored);
        long replay = uploads.complete(id, USER_ID, stored);

        assertEquals(first, replay);
        assertEquals(MediaUploadStatus.COMPLETED, uploads.get(id, USER_ID).status());
        assertEquals(1, jdbc.queryForObject(
                "SELECT count(*) FROM content.media_asset WHERE id = ?", Integer.class, first));
    }

    private boolean createConcurrently(
            CountDownLatch ready,
            CountDownLatch start,
            MediaUploadSessionPort.UploadLimits limits
    ) throws InterruptedException {
        ready.countDown();
        start.await();
        try {
            transactions.executeWithoutResult(status -> uploads.create(
                    newSession(UUID.randomUUID(), null, 1024), limits));
            return true;
        } catch (BusinessException expected) {
            return false;
        }
    }

    private MediaUploadSessionPort.NewSession newSession(UUID id, UUID idempotencyKey, long size) {
        return new MediaUploadSessionPort.NewSession(
                id, USER_ID, "local", "", "content/" + USER_ID + "/" + id + ".mp4",
                "integration.mp4", MediaKind.VIDEO, "video/mp4", size,
                Instant.now().plusSeconds(300), idempotencyKey);
    }

    private MediaUploadSessionPort.UploadLimits limits() {
        return new MediaUploadSessionPort.UploadLimits(5, DAILY_LIMIT);
    }

    @Test
    void quotaUsesBusinessMidnightRegardlessOfDatabaseTimeZone() {
        var date = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"));
        var midnight = date.atStartOfDay(java.time.ZoneId.of("Asia/Shanghai")).toInstant();
        var clock = new com.eypasoft.euframe.common.service.BusinessClock() {
            public Instant now() { return midnight.plusSeconds(1); }
            public java.time.LocalDate today() { return date; }
            public Instant startOfDay(java.time.LocalDate day) { return day.atStartOfDay(java.time.ZoneId.of("Asia/Shanghai")).toInstant(); }
        };
        var adapter = new JdbcMediaUploadSessionAdapter(
                new NamedParameterJdbcTemplate(PostgresIntegrationDatabase.dataSource()),
                JsonMapper.builder().build(), clock);
        var first = adapter.create(newSession(UUID.randomUUID(), null, 10), new MediaUploadSessionPort.UploadLimits(10, 10));
        jdbc.update("UPDATE content.media_upload_session SET created_at=? WHERE session_id=?",
                java.sql.Timestamp.from(midnight.minusSeconds(1)), first.sessionId());
        transactions.executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL TIME ZONE 'Pacific/Honolulu'");
            var second = adapter.create(newSession(UUID.randomUUID(), null, 10), new MediaUploadSessionPort.UploadLimits(10, 10));
            jdbc.update("UPDATE content.media_upload_session SET created_at=? WHERE session_id=?",
                    java.sql.Timestamp.from(midnight), second.sessionId());
            assertThrows(BusinessException.class, () -> adapter.create(newSession(UUID.randomUUID(), null, 1),
                    new MediaUploadSessionPort.UploadLimits(10, 10)));
        });
    }

    private void insertExpiredSession(UUID id, String status, long size) {
        jdbc.update("""
                INSERT INTO content.media_upload_session (
                    session_id, owner_id, storage_location_code, bucket_name, storage_key, original_filename,
                    media_kind, expected_mime_type, expected_size, status, expires_at, created_at
                ) VALUES (?, ?, 'local', '', ?, 'expired.mp4', 'VIDEO', 'video/mp4', ?, ?,
                          CURRENT_TIMESTAMP - INTERVAL '1 minute', CURRENT_TIMESTAMP - INTERVAL '2 minutes')
                """, id, USER_ID, "content/" + USER_ID + "/" + id + ".mp4", size, status);
    }

    private void insertTerminalSession(UUID id, String status, long size) {
        jdbc.update("""
                INSERT INTO content.media_upload_session (
                    session_id, owner_id, storage_location_code, bucket_name, storage_key, original_filename,
                    media_kind, expected_mime_type, expected_size, status, expires_at,
                    aborted_at, failure_code, failure_reason
                ) VALUES (?, ?, 'local', '', ?, 'terminal.mp4', 'VIDEO', 'video/mp4', ?, ?,
                          CURRENT_TIMESTAMP + INTERVAL '5 minutes',
                          CASE WHEN ? = 'ABORTED' THEN CURRENT_TIMESTAMP ELSE NULL END,
                          CASE WHEN ? = 'FAILED' THEN 'TEST' ELSE NULL END,
                          CASE WHEN ? = 'FAILED' THEN 'test' ELSE NULL END)
                """, id, USER_ID, "content/" + USER_ID + "/" + id + ".mp4", size, status,
                status, status, status);
    }

    private void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM content.media_upload_session WHERE owner_id IN (?, ?)", USER_ID, OTHER_USER_ID);
        jdbc.update("DELETE FROM content.media_asset WHERE owner_id IN (?, ?)", USER_ID, OTHER_USER_ID);
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?, ?)", USER_ID, OTHER_USER_ID);
    }

    private static <T> T proxy(Object target, DataSourceTransactionManager manager, Class<T> type) {
        var factory = new ProxyFactory(target);
        factory.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        return type.cast(factory.getProxy());
    }
}
