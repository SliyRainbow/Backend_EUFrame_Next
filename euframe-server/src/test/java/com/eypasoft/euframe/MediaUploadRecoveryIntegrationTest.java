package com.eypasoft.euframe;

import com.eypasoft.euframe.common.model.UploadPolicy;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.content.adapter.out.persistence.JdbcMediaUploadSessionAdapter;
import com.eypasoft.euframe.content.adapter.out.persistence.JdbcMediaUploadWorkAdapter;
import com.eypasoft.euframe.content.application.command.MediaUploadLeaseGuard;
import com.eypasoft.euframe.content.application.command.MediaUploadPolicyValidator;
import com.eypasoft.euframe.content.application.command.MediaUploadWorker;
import com.eypasoft.euframe.content.application.command.UploadedMediaInspector;
import com.eypasoft.euframe.content.application.port.out.MediaUploadSessionPort;
import com.eypasoft.euframe.content.application.port.out.MediaUploadWorkPort;
import com.eypasoft.euframe.content.api.model.MediaKind;
import com.eypasoft.euframe.content.domain.model.MediaUploadStatus;
import com.eypasoft.euframe.objectstorage.InitiateUploadCommand;
import com.eypasoft.euframe.objectstorage.ObjectStorageProvider;
import com.eypasoft.euframe.objectstorage.ObjectStorageProviderRegistry;
import com.eypasoft.euframe.objectstorage.UploadStrategy;
import com.eypasoft.euframe.objectstorage.local.LocalDiskStorageProvider;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import java.io.ByteArrayInputStream;
import java.nio.file.Path;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MediaUploadRecoveryIntegrationTest {
    @TempDir Path directory;
    private static final byte[] CONTENT = {0, 0, 0, 12, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm'};

    @Test
    void twoWorkersRespectLiveClaimsAndFenceAnExpiredWorkerAfterRemoteCompletion() throws Exception {
        var source = PostgresIntegrationDatabase.dataSource();
        var jdbc = new JdbcTemplate(source);
        var named = new NamedParameterJdbcTemplate(source);
        var managerA = new DataSourceTransactionManager(source);
        var managerB = new DataSourceTransactionManager(source);
        var sessionsA = proxy(new JdbcMediaUploadSessionAdapter(named, JsonMapper.builder().build()), managerA, MediaUploadSessionPort.class);
        var sessionsB = proxy(new JdbcMediaUploadSessionAdapter(named, JsonMapper.builder().build()), managerB, MediaUploadSessionPort.class);
        var workA = proxy(new JdbcMediaUploadWorkAdapter(named, sessionsA), managerA, MediaUploadWorkPort.class);
        var workB = proxy(new JdbcMediaUploadWorkAdapter(named, sessionsB), managerB, MediaUploadWorkPort.class);
        var provider = spy(new LocalDiskStorageProvider("local", directory));
        var registry = mock(ObjectStorageProviderRegistry.class);
        when(registry.require("local")).thenReturn(provider);
        var settings = mock(RuntimeSettingsProvider.class);
        when(settings.uploadPolicy()).thenReturn(UploadPolicy.defaults());
        long owner = 9700912;
        jdbc.update("INSERT INTO identity.user_account(id,username,password,role,status,created_at,updated_at,version,token_version) "
                + "VALUES(?,'recovery-two-workers','x','USER',1,now(),now(),0,0)", owner);
        var remoteComplete = new CountDownLatch(1);
        var releaseOldWorker = new CountDownLatch(1);
        var attempts = new AtomicInteger();
        doAnswer(invocation -> {
            var result = invocation.callRealMethod();
            if (attempts.incrementAndGet() == 1) {
                remoteComplete.countDown();
                assertThat(releaseOldWorker.await(10, TimeUnit.SECONDS)).isTrue();
            }
            return result;
        }).when(provider).completeUpload(any());
        try (var leasesA = new MediaUploadLeaseGuard(workA); var leasesB = new MediaUploadLeaseGuard(workB);
             var pool = Executors.newSingleThreadExecutor()) {
            var workerA = new MediaUploadWorker(sessionsA, workA, registry, leasesA,
                    new UploadedMediaInspector(), new MediaUploadPolicyValidator(settings));
            var workerB = new MediaUploadWorker(sessionsB, workB, registry, leasesB,
                    new UploadedMediaInspector(), new MediaUploadPolicyValidator(settings));
            UUID id = create(sessionsA, provider, owner);
            workA.beginCompletion(id, owner);
            jdbc.update("UPDATE content.media_upload_work SET lease_until=now()-interval '1 second' WHERE session_id=?", id);
            var first = pool.submit(workerA::recover);
            try {
                assertThat(remoteComplete.await(5, TimeUnit.SECONDS)).isTrue();
                workerB.recover();
                assertThat(attempts).hasValue(1);
                assertThat(sessionsA.get(id, owner).status()).isEqualTo(MediaUploadStatus.COMPLETING);
                // Simulate A losing its lease while its remote response is delayed.
                jdbc.update("UPDATE content.media_upload_work SET lease_until=now()-interval '1 second' WHERE session_id=?", id);
                workerB.recover();
                assertThat(sessionsB.get(id, owner).status()).isEqualTo(MediaUploadStatus.COMPLETED);
            } finally { releaseOldWorker.countDown(); }
            first.get(5, TimeUnit.SECONDS);
            workerB.recover();
            assertThat(attempts).hasValue(2);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM content.media_asset WHERE owner_id=?", Integer.class, owner)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM content.media_upload_work WHERE session_id=?", Integer.class, id)).isZero();
            assertThat(provider.headObject(com.eypasoft.euframe.objectstorage.StorageObjectRef.ofKey(sessionsB.get(id, owner).storageKey())))
                    .isPresent();
        } finally {
            releaseOldWorker.countDown();
            jdbc.update("DELETE FROM content.media_upload_session WHERE owner_id=?", owner);
            jdbc.update("DELETE FROM content.media_asset WHERE owner_id=?", owner);
            jdbc.update("DELETE FROM identity.user_account WHERE id=?", owner);
        }
    }

    @Test
    void processLossRemoteCleanupFailureAndPostCommitConfirmationAreRecoverable() {
        var source = PostgresIntegrationDatabase.dataSource();
        var jdbc = new JdbcTemplate(source);
        var named = new NamedParameterJdbcTemplate(source);
        var manager = new DataSourceTransactionManager(source);
        var sessions = proxy(new JdbcMediaUploadSessionAdapter(named, JsonMapper.builder().build()), manager, MediaUploadSessionPort.class);
        var work = proxy(new JdbcMediaUploadWorkAdapter(named, sessions), manager, MediaUploadWorkPort.class);
        var provider = spy(new LocalDiskStorageProvider("local", directory));
        var registry = mock(ObjectStorageProviderRegistry.class);
        when(registry.require("local")).thenReturn(provider);
        long owner = 9700911;
        jdbc.update("INSERT INTO identity.user_account(id,username,password,role,status,created_at,updated_at,version,token_version) "
                + "VALUES(?,'recovery-probe','x','USER',1,now(),now(),0,0)", owner);
        try (var leases = new MediaUploadLeaseGuard(work)) {
            var inspector = new UploadedMediaInspector();
            var settings = mock(RuntimeSettingsProvider.class);
            when(settings.uploadPolicy()).thenReturn(UploadPolicy.defaults());
            var worker = new MediaUploadWorker(sessions, work, registry, leases, inspector, new MediaUploadPolicyValidator(settings));
            UUID id = create(sessions, provider, owner);
            var session = sessions.get(id, owner);
            var claim = work.beginCompletion(id, owner).orElseThrow();
            var object = provider.completeUpload(session.uploadContext()).object();
            // Crash between remote complete and recording its result. A fresh worker
            // must recover via the same provider's idempotent completion implementation.
            jdbc.update("UPDATE content.media_upload_work SET lease_until=now()-interval '1 second' WHERE session_id=?", id);
            doThrow(new IllegalStateException("confirmation unavailable")).doNothing().when(provider).confirmRegistration(any());
            worker.recover();
            assertThat(sessions.get(id, owner).status()).isEqualTo(MediaUploadStatus.COMPLETED);
            assertThat(provider.headObject(object)).isPresent();
            assertThat(jdbc.queryForObject("SELECT action FROM content.media_upload_work WHERE session_id=?", String.class, id)).isEqualTo("CONFIRM");
            work.retry(claim, "STALE");
            due(jdbc, id);
            worker.recover();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM content.media_upload_work WHERE session_id=?", Integer.class, id)).isZero();
            verify(provider, never()).deleteObject(object);

            UUID cancelled = create(sessions, provider, owner);
            var cancelledSession = sessions.get(cancelled, owner);
            var cancelledObject = provider.completeUpload(cancelledSession.uploadContext()).object();
            work.requestCleanup(cancelled, owner, true, "USER_ABORTED");
            doThrow(new IllegalStateException("delete unavailable")).doCallRealMethod().when(provider).deleteObject(cancelledObject);
            due(jdbc, cancelled);
            worker.recover();
            assertThat(provider.headObject(cancelledObject)).isPresent();
            assertThat(jdbc.queryForObject("SELECT last_error FROM content.media_upload_work WHERE session_id=?", String.class, cancelled))
                    .isEqualTo("CLEANUP_UNAVAILABLE");
            due(jdbc, cancelled);
            worker.recover();
            assertThat(provider.headObject(cancelledObject)).isEmpty();
            // Successful first deletion retains its verification horizon for late remote effects.
            assertThat(jdbc.queryForObject("SELECT action FROM content.media_upload_work WHERE session_id=?", String.class, cancelled)).isEqualTo("CLEANUP");
        } finally {
            jdbc.update("DELETE FROM content.media_upload_session WHERE owner_id=?", owner);
            jdbc.update("DELETE FROM content.media_asset WHERE owner_id=?", owner);
            jdbc.update("DELETE FROM identity.user_account WHERE id=?", owner);
        }
    }

    private UUID create(MediaUploadSessionPort sessions, ObjectStorageProvider provider, long owner) {
        UUID id = UUID.randomUUID();
        String key = "content/" + id + ".mp4";
        sessions.create(new MediaUploadSessionPort.NewSession(id, owner, "local", "", key, "probe.mp4", MediaKind.VIDEO,
                "video/mp4", CONTENT.length, Instant.now().plusSeconds(600), UUID.randomUUID()), new MediaUploadSessionPort.UploadLimits(3, 1000));
        var upload = provider.initiateUpload(new InitiateUploadCommand(key, CONTENT.length, "video/mp4", "probe.mp4"));
        var session = sessions.markUploading(id, owner, UploadStrategy.PROXY_MULTIPART, upload);
        provider.uploadProxyPart(session.uploadContext(), 1, CONTENT.length, new ByteArrayInputStream(CONTENT));
        return id;
    }

    private void due(JdbcTemplate jdbc, UUID id) {
        jdbc.update("UPDATE content.media_upload_work SET available_at=now()-interval '1 second' WHERE session_id=?", id);
    }

    private <T> T proxy(Object target, DataSourceTransactionManager manager, Class<T> type) {
        var proxy = new ProxyFactory(target);
        proxy.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        return type.cast(proxy.getProxy());
    }
}
