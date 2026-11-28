package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.UploadCategory;
import com.eypasoft.euframe.common.model.UploadPolicy;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.content.application.port.out.MediaUploadSessionPort;
import com.eypasoft.euframe.content.application.port.out.MediaUploadWorkPort;
import com.eypasoft.euframe.content.domain.model.MediaKind;
import com.eypasoft.euframe.content.domain.model.MediaUploadStatus;
import com.eypasoft.euframe.objectstorage.CompletedObject;
import com.eypasoft.euframe.objectstorage.ObjectStorageProvider;
import com.eypasoft.euframe.objectstorage.ObjectStorageProviderRegistry;
import com.eypasoft.euframe.objectstorage.StorageObjectRef;
import com.eypasoft.euframe.objectstorage.UploadStrategy;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.ByteArrayInputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MediaUploadPolicyEnforcementTest {
    private static final Instant NOW = Instant.parse("2026-11-05T00:00:00Z");
    private final UUID sessionId = UUID.randomUUID();
    private final RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
    private final MediaUploadSessionPort sessions = mock(MediaUploadSessionPort.class);
    private final MediaUploadWorkPort work = mock(MediaUploadWorkPort.class);
    private final ObjectStorageProviderRegistry providers = mock(ObjectStorageProviderRegistry.class);
    private final ObjectStorageProvider provider = mock(ObjectStorageProvider.class);
    private final UploadedMediaInspector inspector = mock(UploadedMediaInspector.class);
    private final MediaUploadLeaseGuard leases = mock(MediaUploadLeaseGuard.class);
    private final MediaUploadPolicyValidator uploadPolicy = new MediaUploadPolicyValidator(settings);
    private final MediaUploadWorker worker = new MediaUploadWorker(sessions, work, providers, leases, inspector, uploadPolicy);
    private final MediaUploadWorkPort.Work claim = new MediaUploadWorkPort.Work(
            sessionId, 9, MediaUploadWorkPort.Action.COMPLETE, UUID.randomUUID(), null);
    private final StorageObjectRef object = new StorageObjectRef("content/9/file.mp4", "object-42");
    private final MediaUploadSessionPort.StoredMediaObject stored = new MediaUploadSessionPort.StoredMediaObject(
            "object-42", "video/mp4", 32, null, null, null, null, Map.of());

    @BeforeEach
    void prepareUpload() {
        when(settings.uploadPolicy()).thenReturn(UploadPolicy.defaults());
        when(sessions.get(sessionId, 9)).thenReturn(session(MediaUploadStatus.UPLOADING, null));
        when(providers.require("s3")).thenReturn(provider);
        when(provider.completeUpload(any())).thenReturn(new CompletedObject(object, 32, "etag"));
        when(inspector.inspect(any(), any(), any())).thenReturn(stored);
        when(leases.watch(any(MediaUploadWorkPort.Work.class))).thenReturn(mock(MediaUploadLeaseGuard.Lease.class));
        when(work.registerAsset(claim, stored)).thenReturn(42L);
    }

    @ParameterizedTest
    @MethodSource("restrictivePolicies")
    void existingSessionsCannotGetNewGrantsOrCompleteAgainstStricterRules(UploadPolicy policy) {
        when(settings.uploadPolicy()).thenReturn(policy);

        assertThatThrownBy(() -> service().authorizePart(sessionId, 9, 1))
                .isInstanceOfSatisfying(BusinessException.class, failure -> assertThat(failure.getStatus()).isEqualTo(400));
        assertThatThrownBy(() -> worker.complete(claim))
                .isInstanceOfSatisfying(BusinessException.class, failure -> assertThat(failure.getStatus()).isEqualTo(400));

        verifyNoInteractions(providers, provider, inspector);
        verify(work).reject(claim, "CONTENT_REJECTED");
        verify(work, never()).registerAsset(any(), any());
    }

    @Test
    void closedCategoriesRejectProxyBytesBeforeAnyStorageWork() {
        when(settings.uploadPolicy()).thenReturn(videoPolicy(List.of(), 32));
        assertThatThrownBy(() -> service().uploadProxyPart(sessionId, 9, 1, "application/octet-stream", 32,
                new ByteArrayInputStream(new byte[32])))
                .isInstanceOf(BusinessException.class).hasMessage("站点暂未开放这类文件的上传");
        verifyNoInteractions(providers, provider, work);
    }

    @Test
    void policyChangesDuringInspectionPreventRegistration() {
        when(inspector.inspect(any(), any(), any())).thenAnswer(invocation -> {
            when(settings.uploadPolicy()).thenReturn(videoPolicy(List.of(), 32));
            return stored;
        });

        assertThatThrownBy(() -> worker.complete(claim))
                .isInstanceOf(BusinessException.class).hasMessage("站点暂未开放这类文件的上传");

        verify(work).rememberObject(claim, object.providerObjectId());
        verify(work).reject(claim, "CONTENT_REJECTED");
        verify(work, never()).registerAsset(any(), any());
    }

    @Test
    void settingsFailureBeforeCompletionPreservesTheRetryTask() {
        when(settings.uploadPolicy()).thenThrow(new BusinessException(503, "上传规则暂不可用"));

        assertThatThrownBy(() -> worker.complete(claim)).isInstanceOfSatisfying(BusinessException.class,
                failure -> assertThat(failure.getStatus()).isEqualTo(503));

        verify(work).retry(claim, "PROCESSING_UNAVAILABLE");
        verify(work, never()).reject(any(), any());
        verifyNoInteractions(providers, provider, inspector);
    }

    @Test
    void settingsFailureAfterInspectionPreservesTheObjectWithoutRegisteringIt() {
        when(settings.uploadPolicy()).thenReturn(UploadPolicy.defaults())
                .thenThrow(new BusinessException(503, "上传规则暂不可用"));

        assertThatThrownBy(() -> worker.complete(claim)).isInstanceOfSatisfying(BusinessException.class,
                failure -> assertThat(failure.getStatus()).isEqualTo(503));

        verify(work).rememberObject(claim, object.providerObjectId());
        verify(work).retry(claim, "PROCESSING_UNAVAILABLE");
        verify(work, never()).reject(any(), any());
        verify(work, never()).registerAsset(any(), any());
        verify(provider, never()).deleteObject(any());
    }

    @Test
    void recoveredCompletionUsesTheSameCurrentRules() {
        when(settings.uploadPolicy()).thenReturn(videoPolicy(List.of(), 32));
        when(work.claim(1)).thenReturn(List.of(claim), List.of());

        worker.recover();

        verify(work).reject(claim, "CONTENT_REJECTED");
        verifyNoInteractions(providers, provider, inspector);
    }

    @Test
    void successfulCompletionRechecksRulesImmediatelyBeforeRegistration() {
        var result = worker.complete(claim);

        assertThat(result.assetId()).isEqualTo("42");
        assertThat(result.status()).isEqualTo(MediaUploadStatus.COMPLETED);
        verify(settings, times(2)).uploadPolicy();
        verify(work).registerAsset(claim, stored);
    }

    @Test
    void completedAssetsRemainIdempotentAndReadableWhenPolicyIsUnavailable() {
        when(sessions.get(sessionId, 9)).thenReturn(session(MediaUploadStatus.COMPLETED, 42L));
        when(settings.uploadPolicy()).thenThrow(new BusinessException(503, "上传规则暂不可用"));

        assertThat(service().complete(sessionId, 9).assetId()).isEqualTo("42");
        assertThat(service().getSession(sessionId, 9).assetId()).isEqualTo("42");
        verify(settings, never()).uploadPolicy();
        verifyNoInteractions(work, providers, provider, inspector);
    }

    @Test
    void unavailablePolicyDoesNotPreventCancellingOrCleaningUpAnUpload() {
        when(settings.uploadPolicy()).thenThrow(new BusinessException(503, "上传规则暂不可用"));
        service().abort(sessionId, 9);
        verify(work).requestCleanup(sessionId, 9, true, "USER_ABORTED");

        var cleanup = new MediaUploadWorkPort.Work(sessionId, 9, MediaUploadWorkPort.Action.CLEANUP, UUID.randomUUID(), "object-42");
        when(sessions.get(sessionId, 9)).thenReturn(session(MediaUploadStatus.ABORTED, null));
        when(work.claim(1)).thenReturn(List.of(cleanup), List.of());
        worker.recover();

        verify(provider).cleanupUpload(session(MediaUploadStatus.ABORTED, null).uploadContext(), "object-42");
        verify(work).finish(cleanup);
        verify(settings, never()).uploadPolicy();
    }

    private MediaUploadService service() {
        return new MediaUploadService(sessions, providers, work, worker, leases, uploadPolicy,
                Duration.ofHours(24), Clock.fixed(NOW, ZoneOffset.UTC), 3, 20L * 1024 * 1024 * 1024);
    }

    private MediaUploadSessionPort.SessionView session(MediaUploadStatus status, Long assetId) {
        return new MediaUploadSessionPort.SessionView(sessionId, 9, "s3", "bucket", "content/9/file.mp4", "file.mp4",
                MediaKind.VIDEO, "video/mp4", 32, NOW.plusSeconds(3600), UploadStrategy.DIRECT_MULTIPART,
                32L, 1, "upload-id", null, NOW, status, assetId, null, null, null);
    }

    private static Stream<UploadPolicy> restrictivePolicies() {
        return Stream.of(videoPolicy(List.of(), 32), videoPolicy(List.of("webm"), 32), videoPolicy(List.of("mp4"), 31));
    }

    private static UploadPolicy videoPolicy(List<String> extensions, long maxBytes) {
        return new UploadPolicy(Map.of(UploadCategory.VIDEO, new UploadPolicy.Rule(extensions, maxBytes)));
    }
}
