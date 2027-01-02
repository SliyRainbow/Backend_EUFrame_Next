package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.port.out.MediaUploadSessionPort;
import com.eypasoft.euframe.content.application.port.out.MediaUploadWorkPort;
import com.eypasoft.euframe.content.api.model.MediaKind;
import com.eypasoft.euframe.content.domain.model.MediaUploadStatus;
import com.eypasoft.euframe.objectstorage.InitiatedUpload;
import com.eypasoft.euframe.objectstorage.StorageConstraints;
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
import java.util.Map;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JdbcMediaUploadWorkIntegrationTest {
    private static final long OWNER = 9700901;
    private JdbcTemplate jdbc;
    private MediaUploadSessionPort sessions;
    private MediaUploadWorkPort work;
    private TransactionTemplate transactions;
    private UUID id;

    @BeforeEach void setup() {
        var source = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(source);
        var named = new NamedParameterJdbcTemplate(source);
        var manager = new DataSourceTransactionManager(source);
        transactions = new TransactionTemplate(manager);
        sessions = proxy(new JdbcMediaUploadSessionAdapter(named, JsonMapper.builder().build()), manager, MediaUploadSessionPort.class);
        work = proxy(new JdbcMediaUploadWorkAdapter(named, sessions), manager, MediaUploadWorkPort.class);
        jdbc.update("INSERT INTO identity.user_account(id,username,password,role,status,created_at,updated_at,version,token_version) "
                + "VALUES(?,'work-probe','x','USER',1,now(),now(),0,0)", OWNER);
        id = UUID.randomUUID();
        sessions.create(new MediaUploadSessionPort.NewSession(id, OWNER, "local", "", "content/" + id, "probe.mp4", MediaKind.VIDEO,
                        "video/mp4", 12, Instant.now().plusSeconds(300), UUID.randomUUID()),
                new MediaUploadSessionPort.UploadLimits(3, 20L * 1024 * 1024 * 1024));
        sessions.markUploading(id, OWNER, UploadStrategy.PROXY_MULTIPART, new InitiatedUpload(id.toString(), new StorageConstraints.PartLayout(12, 1)));
    }
    @AfterEach void cleanup() {
        jdbc.update("DELETE FROM content.media_upload_session WHERE owner_id=?", OWNER);
        jdbc.update("DELETE FROM content.media_asset WHERE owner_id=?", OWNER);
        jdbc.update("DELETE FROM identity.user_account WHERE id=?", OWNER);
    }

    @Test void activePartsBlockCompletionAndCompletingBlocksNewParts() {
        var part = work.beginPart(id, OWNER, "part:1");
        assertThatThrownBy(() -> work.beginCompletion(id, OWNER)).isInstanceOf(BusinessException.class);
        work.endPart(part);
        var claim = work.beginCompletion(id, OWNER).orElseThrow();
        assertThat(claim.action()).isEqualTo(MediaUploadWorkPort.Action.COMPLETE);
        assertThatThrownBy(() -> work.beginPart(id, OWNER, "part:1")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> work.beginCompletion(id, OWNER)).isInstanceOf(BusinessException.class);
    }

    @Test void preservesR2MultipartUploadIdsLongerThan255Characters() {
        UUID direct = UUID.randomUUID();
        String providerUploadId = "r2-upload-" + "a".repeat(512);
        sessions.create(new MediaUploadSessionPort.NewSession(direct, OWNER, "local", "", "content/" + direct,
                        "probe.mp4", MediaKind.VIDEO, "video/mp4", 12, Instant.now().plusSeconds(300), UUID.randomUUID()),
                new MediaUploadSessionPort.UploadLimits(3, 20L * 1024 * 1024 * 1024));
        var uploading = sessions.markUploading(direct, OWNER, UploadStrategy.DIRECT_MULTIPART,
                new InitiatedUpload(providerUploadId, new StorageConstraints.PartLayout(12, 1)));
        assertThat(uploading.providerUploadId()).isEqualTo(providerUploadId);
        assertThat(sessions.get(direct, OWNER).providerUploadId()).isEqualTo(providerUploadId);
    }

    @Test void expiredPartCannotOverwriteItsSuccessorEvenWhileSessionRemainsUploading() {
        var stale = work.beginPart(id, OWNER, "part:1");
        jdbc.update("UPDATE content.media_upload_part_lease SET lease_until=now()-interval '1 second' WHERE session_id=?", id);
        var current = work.beginPart(id, OWNER, "part:1");
        var part = new com.eypasoft.euframe.objectstorage.StoredPart(1, 12, "current", Instant.now());
        work.recordPart(current, part);
        assertThatThrownBy(() -> work.recordPart(stale, new com.eypasoft.euframe.objectstorage.StoredPart(1, 12, "stale", Instant.now())))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> work.replaceParts(stale, java.util.List.of())).isInstanceOf(BusinessException.class);
        assertThat(sessions.listRecordedParts(id, OWNER)).singleElement().extracting(com.eypasoft.euframe.objectstorage.StoredPart::etag)
                .isEqualTo("current");
        work.endPart(stale);
        assertThatThrownBy(() -> work.beginCompletion(id, OWNER)).isInstanceOf(BusinessException.class);
    }

    @Test void expiredWorkerCannotCommitAfterAnotherWorkerClaimsTheJob() {
        var old = work.beginCompletion(id, OWNER).orElseThrow();
        jdbc.update("UPDATE content.media_upload_work SET lease_until=now()-interval '1 second' WHERE session_id=?", id);
        var current = work.claim(1).getFirst();
        assertThat(current.token()).isNotEqualTo(old.token());
        assertThatThrownBy(() -> work.registerAsset(old, object())).isInstanceOf(BusinessException.class);
        long asset = work.registerAsset(current, object());
        assertThat(asset).isPositive();
        assertThat(jdbc.queryForObject("SELECT action FROM content.media_upload_work WHERE session_id=?", String.class, id)).isEqualTo("CONFIRM");
        var confirmation = work.claim(1).getFirst();
        work.finish(confirmation);
        assertThat(work.claim(1)).isEmpty();
    }

    @Test void cancellationPersistsCleanupAndFencesTheInFlightCompletion() {
        var completing = work.beginCompletion(id, OWNER).orElseThrow();
        work.rememberObject(completing, "object-1");
        work.requestCleanup(id, OWNER, true, "USER_ABORTED");
        assertThatThrownBy(() -> work.registerAsset(completing, object())).isInstanceOf(BusinessException.class);
        assertThat(work.claim(1)).isEmpty();
        jdbc.update("UPDATE content.media_upload_work SET available_at=now()-interval '1 second' WHERE session_id=?", id);
        var cleanup = work.claim(1).getFirst();
        assertThat(cleanup.action()).isEqualTo(MediaUploadWorkPort.Action.CLEANUP);
        assertThat(cleanup.providerObjectId()).isEqualTo("object-1");
        work.retry(cleanup, "REMOTE_UNAVAILABLE");
        assertThat(jdbc.queryForObject("SELECT last_error FROM content.media_upload_work WHERE session_id=?", String.class, id))
                .isEqualTo("REMOTE_UNAVAILABLE");
    }

    @Test void completedAssetCannotBeCancelled() {
        var claim = work.beginCompletion(id, OWNER).orElseThrow();
        work.registerAsset(claim, object());
        assertThatThrownBy(() -> work.requestCleanup(id, OWNER, true, "ABORT")).isInstanceOf(BusinessException.class);
    }

    @Test void expiredPartOperationsReportGoneBeforeAndAfterCleanupScheduling() {
        expireSession();
        assertThatThrownBy(() -> work.beginPart(id, OWNER, "list"))
                .isInstanceOfSatisfying(BusinessException.class, failure -> assertThat(failure.getStatus()).isEqualTo(410));
        sessions.expireTimedOut(OWNER);
        assertThatThrownBy(() -> work.beginPart(id, OWNER, "list"))
                .isInstanceOfSatisfying(BusinessException.class, failure -> assertThat(failure.getStatus()).isEqualTo(410));
    }

    @Test void replacingAnExpiredSessionKeepsItsRemoteCleanupDurable() {
        expireSession();
        UUID replacement = UUID.randomUUID();

        sessions.create(new MediaUploadSessionPort.NewSession(replacement, OWNER, "local", "", "content/" + replacement,
                        "replacement.mp4", MediaKind.VIDEO, "video/mp4", 12, Instant.now().plusSeconds(300), UUID.randomUUID()),
                new MediaUploadSessionPort.UploadLimits(1, 12));

        assertThat(sessions.get(id, OWNER).status()).isEqualTo(MediaUploadStatus.EXPIRED);
        assertCleanupQueued(id);
        assertThat(work.claim(1)).isEmpty();
        assertThat(sessions.get(replacement, OWNER).status()).isEqualTo(MediaUploadStatus.CREATED);
    }

    @Test void requestDrivenExpiryQueuesTheSameCleanupAsTheBackgroundWorker() {
        expireSession();

        assertThat(sessions.expireTimedOut(OWNER)).isEqualTo(1);
        assertCleanupQueued(id);
        assertThat(sessions.expireTimedOut(OWNER)).isZero();
        assertThat(work.enqueueExpired(50)).isZero();
        assertCleanupQueued(id);
    }

    @Test void failedProviderInitializationQueuesCleanupWithoutAnUploadContext() {
        UUID uninitialized = UUID.randomUUID();
        sessions.create(new MediaUploadSessionPort.NewSession(uninitialized, OWNER, "local", "", "content/" + uninitialized,
                        "uninitialized.mp4", MediaKind.VIDEO, "video/mp4", 12, Instant.now().plusSeconds(300), UUID.randomUUID()),
                new MediaUploadSessionPort.UploadLimits(3, 100));

        sessions.fail(uninitialized, OWNER, "PROVIDER_UNAVAILABLE", "上传初始化失败");

        assertThat(sessions.get(uninitialized, OWNER).status()).isEqualTo(MediaUploadStatus.FAILED);
        assertThat(sessions.get(uninitialized, OWNER).providerUploadId()).isNull();
        assertCleanupQueued(uninitialized);
    }

    @Test void repeatedCancellationPreservesTheActiveCleanupLeaseAndAbortTime() {
        work.requestCleanup(id, OWNER, true, "USER_ABORTED");
        Instant abortedAt = sessions.get(id, OWNER).abortedAt();
        jdbc.update("UPDATE content.media_upload_work SET available_at=now()-interval '1 second' WHERE session_id=?", id);
        var cleanup = work.claim(1).getFirst();

        work.requestCleanup(id, OWNER, true, "USER_ABORTED");

        assertThat(sessions.get(id, OWNER).abortedAt()).isEqualTo(abortedAt);
        assertThat(jdbc.queryForObject("SELECT token FROM content.media_upload_work WHERE session_id=?", UUID.class, id))
                .isEqualTo(cleanup.token());
    }

    @Test void uninitializedLegacySessionCannotBypassTheCompletionWorkflow() {
        jdbc.update("UPDATE content.media_upload_session SET upload_strategy=NULL, provider_upload_id=NULL, part_size=NULL, total_parts=NULL "
                + "WHERE session_id=?", id);

        assertThatThrownBy(() -> sessions.complete(id, OWNER, object())).isInstanceOf(BusinessException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM content.media_asset WHERE owner_id=?", Long.class, OWNER)).isZero();
    }

    private void assertCleanupQueued(UUID sessionId) {
        assertThat(jdbc.queryForList("SELECT action FROM content.media_upload_work WHERE session_id=?", String.class, sessionId))
                .containsExactly("CLEANUP");
    }

    @Test void cancellationAndCleanupRollBackTogether() {
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
            work.requestCleanup(id, OWNER, true, "USER_ABORTED");
            assertCleanupQueued(id);
            throw new IllegalStateException("rollback-probe");
        })).isInstanceOf(IllegalStateException.class).hasMessage("rollback-probe");

        assertThat(sessions.get(id, OWNER).status()).isEqualTo(MediaUploadStatus.UPLOADING);
        assertThat(jdbc.queryForList("SELECT action FROM content.media_upload_work WHERE session_id=?", String.class, id)).isEmpty();
    }

    @Test void expiryPreservesACompletionAlreadyClaimedBeforeItsDeadline() {
        var completing = work.beginCompletion(id, OWNER).orElseThrow();
        expireSession();

        assertThat(sessions.expireTimedOut(OWNER)).isZero();
        assertThat(work.enqueueExpired(50)).isZero();
        assertThat(work.registerAsset(completing, object())).isPositive();
        assertThat(sessions.get(id, OWNER).status()).isEqualTo(MediaUploadStatus.COMPLETED);
    }

    @Test void enqueueExpiredBatchesMultipleSessionsAndDeletesExpiredPartLeases() {
        UUID second = createUploadingSession();
        UUID active = createUploadingSession();
        work.beginPart(id, OWNER, "part:1");
        work.beginPart(second, OWNER, "part:1");
        jdbc.update("UPDATE content.media_upload_part_lease SET lease_until=now()-interval '1 second' WHERE session_id IN (?,?)", id, second);
        long firstVersionBefore = versionOf(id);
        long secondVersionBefore = versionOf(second);
        long activeVersionBefore = versionOf(active);
        expireSession(id);
        expireSession(second);

        assertThat(work.enqueueExpired(50)).isEqualTo(2);

        assertThat(sessions.get(id, OWNER).status()).isEqualTo(MediaUploadStatus.EXPIRED);
        assertThat(sessions.get(second, OWNER).status()).isEqualTo(MediaUploadStatus.EXPIRED);
        assertThat(sessions.get(active, OWNER).status()).isEqualTo(MediaUploadStatus.UPLOADING);
        assertThat(versionOf(id)).isEqualTo(firstVersionBefore + 1);
        assertThat(versionOf(second)).isEqualTo(secondVersionBefore + 1);
        assertThat(versionOf(active)).isEqualTo(activeVersionBefore);
        assertCleanupQueued(id);
        assertCleanupQueued(second);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM content.media_upload_part_lease WHERE session_id IN (?,?)", Long.class, id, second))
                .isZero();
    }

    @Test void enqueueExpiredIsANoOpWhenNoSessionsAreExpired() {
        work.beginPart(id, OWNER, "part:1");
        jdbc.update("UPDATE content.media_upload_part_lease SET lease_until=now()-interval '1 second' WHERE session_id=?", id);
        long versionBefore = versionOf(id);

        assertThat(work.enqueueExpired(50)).isZero();

        assertThat(sessions.get(id, OWNER).status()).isEqualTo(MediaUploadStatus.UPLOADING);
        assertThat(versionOf(id)).isEqualTo(versionBefore);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM content.media_upload_part_lease WHERE session_id=?", Long.class, id))
                .isEqualTo(1L);
    }

    @Test void claimBatchesMultipleReadyRowsWithDistinctTokens() {
        UUID second = createUploadingSession();
        UUID third = createUploadingSession();
        work.requestCleanup(id, OWNER, true, "USER_ABORTED");
        work.requestCleanup(second, OWNER, true, "USER_ABORTED");
        work.requestCleanup(third, OWNER, true, "USER_ABORTED");
        jdbc.update("UPDATE content.media_upload_work SET available_at=now()-interval '1 second' WHERE session_id IN (?,?,?)",
                id, second, third);

        var claimed = work.claim(2);

        assertThat(claimed).hasSize(2);
        assertThat(claimed).extracting(MediaUploadWorkPort.Work::token).doesNotContainNull().doesNotHaveDuplicates();
        assertThat(claimed).extracting(MediaUploadWorkPort.Work::action).containsOnly(MediaUploadWorkPort.Action.CLEANUP);
        assertThat(claimed).extracting(MediaUploadWorkPort.Work::ownerId).containsOnly(OWNER);
        for (var item : claimed) {
            assertThat(jdbc.queryForObject("SELECT attempts FROM content.media_upload_work WHERE session_id=?", Integer.class, item.sessionId()))
                    .isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT token FROM content.media_upload_work WHERE session_id=?", UUID.class, item.sessionId()))
                    .isEqualTo(item.token());
        }

        var remaining = work.claim(5);
        assertThat(remaining).singleElement().satisfies(item -> {
            assertThat(item.token()).isNotNull();
            assertThat(claimed).extracting(MediaUploadWorkPort.Work::sessionId).doesNotContain(item.sessionId());
            assertThat(claimed).extracting(MediaUploadWorkPort.Work::token).doesNotContain(item.token());
        });
        assertThat(work.claim(5)).isEmpty();
    }

    private UUID createUploadingSession() {
        UUID sessionId = UUID.randomUUID();
        sessions.create(new MediaUploadSessionPort.NewSession(sessionId, OWNER, "local", "", "content/" + sessionId, "probe.mp4", MediaKind.VIDEO,
                        "video/mp4", 12, Instant.now().plusSeconds(300), UUID.randomUUID()),
                new MediaUploadSessionPort.UploadLimits(5, 20L * 1024 * 1024 * 1024));
        sessions.markUploading(sessionId, OWNER, UploadStrategy.PROXY_MULTIPART,
                new InitiatedUpload(sessionId.toString(), new StorageConstraints.PartLayout(12, 1)));
        return sessionId;
    }

    private long versionOf(UUID sessionId) {
        return jdbc.queryForObject("SELECT version FROM content.media_upload_session WHERE session_id=?", Long.class, sessionId);
    }

    private void expireSession() {
        expireSession(id);
    }

    private void expireSession(UUID sessionId) {
        jdbc.update("UPDATE content.media_upload_session SET created_at=now()-interval '2 minutes', "
                + "expires_at=now()-interval '1 second' WHERE session_id=?", sessionId);
    }

    private MediaUploadSessionPort.StoredMediaObject object() {
        return new MediaUploadSessionPort.StoredMediaObject("object-" + id, "video/mp4", 12, "a".repeat(64), null, null, null, Map.of());
    }
    private static <T>T proxy(Object target, DataSourceTransactionManager manager, Class<T> type) {
        var factory = new ProxyFactory(target);
        factory.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        return type.cast(factory.getProxy());
    }
}
