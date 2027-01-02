package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.api.model.MediaKind;
import com.eypasoft.euframe.content.application.port.out.MediaUploadSessionPort;
import com.eypasoft.euframe.objectstorage.InitiatedUpload;
import com.eypasoft.euframe.objectstorage.StorageConstraints;
import com.eypasoft.euframe.objectstorage.StoredPart;
import com.eypasoft.euframe.objectstorage.UploadStrategy;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class JdbcMediaUploadSessionAdapterIntegrationTest {

    private static final long USER_ID = 9_700_801L;
    private static final long DAILY_LIMIT = 20L * 1024 * 1024 * 1024;
    private static final long PART_SIZE = 1024L;
    private static final int TOTAL_PARTS = 500;
    private static final long LAST_PART_SIZE = 512L;

    private DataSource dataSource;
    private JdbcTemplate jdbc;
    private CountingNamedJdbc countingJdbc;
    private MediaUploadSessionPort sessions;

    @BeforeEach
    void setUp() {
        dataSource = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(dataSource);
        countingJdbc = new CountingNamedJdbc(dataSource);
        var manager = new DataSourceTransactionManager(dataSource);
        sessions = proxy(
                new JdbcMediaUploadSessionAdapter(countingJdbc, JsonMapper.builder().build()),
                manager,
                MediaUploadSessionPort.class
        );
        cleanup();
        jdbc.update("""
                INSERT INTO identity.user_account (
                    id, created_at, updated_at, username, password, role, status, version, token_version
                ) VALUES (?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, ?, 'integration-test', 'USER', 1, 0, 0)
                """, USER_ID, "__media_session_batch_it__");
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void replacePartsPersistsFiveHundredPartsInASingleBatchInsertStatement() {
        UUID sessionId = createUploadingSession(TOTAL_PARTS);
        List<StoredPart> parts = new ArrayList<>(TOTAL_PARTS);
        Instant baseTime = Instant.parse("2026-07-19T00:00:00Z");
        for (int partNumber = TOTAL_PARTS; partNumber >= 1; partNumber--) {
            long byteSize = partNumber < TOTAL_PARTS ? PART_SIZE : LAST_PART_SIZE;
            String etag = partNumber % 25 == 0 ? null : "etag-" + partNumber;
            Instant uploadedAt = partNumber % 10 == 0 ? null : baseTime.plusSeconds(partNumber);
            parts.add(new StoredPart(partNumber, byteSize, etag, uploadedAt));
        }

        countingJdbc.reset();
        sessions.replaceParts(sessionId, USER_ID, parts);

        assertThat(countingJdbc.partInsertCount.get()).isEqualTo(1);
        assertThat(countingJdbc.partDeleteCount.get()).isEqualTo(1);

        List<StoredPart> recorded = sessions.listRecordedParts(sessionId, USER_ID);
        assertThat(recorded).hasSize(TOTAL_PARTS);
        assertThat(recorded.getFirst().partNumber()).isEqualTo(1);
        assertThat(recorded.getFirst().byteSize()).isEqualTo(PART_SIZE);
        assertThat(recorded.getFirst().etag()).isEqualTo("etag-1");
        assertThat(recorded.getFirst().uploadedAt()).isEqualTo(baseTime.plusSeconds(1));

        StoredPart part10 = recorded.get(9);
        assertThat(part10.partNumber()).isEqualTo(10);
        assertThat(part10.uploadedAt()).isNotNull();

        StoredPart part25 = recorded.get(24);
        assertThat(part25.partNumber()).isEqualTo(25);
        assertThat(part25.etag()).isNull();

        StoredPart last = recorded.getLast();
        assertThat(last.partNumber()).isEqualTo(TOTAL_PARTS);
        assertThat(last.byteSize()).isEqualTo(LAST_PART_SIZE);
        assertThat(last.etag()).isNull();
        assertThat(last.uploadedAt()).isNotNull();
    }

    @Test
    void replacePartsWithEmptyListDeletesExistingPartsWithoutExecutingInsert() {
        UUID sessionId = createUploadingSession(3);
        sessions.replaceParts(sessionId, USER_ID, List.of(
                new StoredPart(1, PART_SIZE, "etag-1", Instant.parse("2026-07-19T00:00:01Z")),
                new StoredPart(2, PART_SIZE, "etag-2", null)
        ));
        assertThat(sessions.listRecordedParts(sessionId, USER_ID)).hasSize(2);

        countingJdbc.reset();
        sessions.replaceParts(sessionId, USER_ID, List.of());

        assertThat(countingJdbc.partDeleteCount.get()).isEqualTo(1);
        assertThat(countingJdbc.partInsertCount.get()).isZero();
        assertThat(sessions.listRecordedParts(sessionId, USER_ID)).isEmpty();
    }

    private UUID createUploadingSession(int totalParts) {
        UUID sessionId = UUID.randomUUID();
        long expectedSize = PART_SIZE * (totalParts - 1L) + LAST_PART_SIZE;
        sessions.create(new MediaUploadSessionPort.NewSession(
                sessionId, USER_ID, "s3", "bucket", "content/" + USER_ID + "/" + sessionId + ".mp4",
                "batch.mp4", MediaKind.VIDEO, "video/mp4", expectedSize,
                Instant.now().plusSeconds(300), UUID.randomUUID()
        ), new MediaUploadSessionPort.UploadLimits(5, DAILY_LIMIT));
        sessions.markUploading(sessionId, USER_ID, UploadStrategy.DIRECT_MULTIPART,
                new InitiatedUpload("upload-" + sessionId, new StorageConstraints.PartLayout(PART_SIZE, totalParts)));
        return sessionId;
    }

    private void cleanup() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM content.media_upload_session WHERE owner_id = ?", USER_ID);
        jdbc.update("DELETE FROM content.media_asset WHERE owner_id = ?", USER_ID);
        jdbc.update("DELETE FROM identity.user_account WHERE id = ?", USER_ID);
    }

    private static <T> T proxy(Object target, DataSourceTransactionManager manager, Class<T> type) {
        var factory = new ProxyFactory(target);
        factory.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        return type.cast(factory.getProxy());
    }

    private static final class CountingNamedJdbc extends NamedParameterJdbcTemplate {
        private final AtomicInteger partInsertCount = new AtomicInteger();
        private final AtomicInteger partDeleteCount = new AtomicInteger();

        private CountingNamedJdbc(DataSource dataSource) {
            super(dataSource);
        }

        private void reset() {
            partInsertCount.set(0);
            partDeleteCount.set(0);
        }

        @Override
        public int update(String sql, SqlParameterSource paramSource) {
            recordSql(sql);
            return super.update(sql, paramSource);
        }

        private void recordSql(String sql) {
            String normalized = sql.trim().toLowerCase(Locale.ROOT);
            if (normalized.startsWith("insert into content.media_upload_part")) {
                partInsertCount.incrementAndGet();
            } else if (normalized.startsWith("delete from content.media_upload_part")) {
                partDeleteCount.incrementAndGet();
            }
        }
    }
}
