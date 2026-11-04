package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.service.ScheduledTaskRunner;
import com.eypasoft.euframe.content.application.port.out.MediaUploadSessionPort;
import com.eypasoft.euframe.content.domain.model.MediaKind;
import com.eypasoft.euframe.content.domain.model.MediaUploadStatus;
import com.eypasoft.euframe.objectstorage.ObjectStorageProvider;
import com.eypasoft.euframe.objectstorage.ObjectStorageProviderRegistry;
import com.eypasoft.euframe.objectstorage.ProviderDescriptor;
import com.eypasoft.euframe.objectstorage.UploadStrategy;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExpiredMediaUploadReconcilerTest {

    private final MediaUploadSessionPort sessions = mock(MediaUploadSessionPort.class);
    private final ObjectStorageProviderRegistry providers = mock(ObjectStorageProviderRegistry.class);
    private final ScheduledTaskRunner taskLock = mock(ScheduledTaskRunner.class);
    private final ExpiredMediaUploadReconciler reconciler =
            new ExpiredMediaUploadReconciler(sessions, providers, taskLock,
                    mock(com.eypasoft.euframe.content.application.port.out.MediaObjectRegistrationQuery.class));

    private void runDirectlyUnderTheLease() {
        doAnswer(call -> {
            call.getArgument(2, Runnable.class).run();
            return true;
        }).when(taskLock).tryRun(anyString(), any(Duration.class), any(Runnable.class));
    }

    private static ObjectStorageProvider provider(String locationCode) {
        ObjectStorageProvider provider = mock(ObjectStorageProvider.class);
        ProviderDescriptor descriptor = mock(ProviderDescriptor.class);
        when(descriptor.locationCode()).thenReturn(locationCode);
        when(provider.describe()).thenReturn(descriptor);
        return provider;
    }

    @Test
    void legacyReconcilerDoesNotBypassDurableWorkForExpiredSessions() {
        runDirectlyUnderTheLease();
        UUID sessionId = UUID.randomUUID();
        MediaUploadSessionPort.SessionView session = new MediaUploadSessionPort.SessionView(
                sessionId, 7L, "local", "bucket", "key/file.bin", "file.bin",
                MediaKind.VIDEO, "video/mp4", 1024L,
                Instant.now().minusSeconds(60), UploadStrategy.PROXY_MULTIPART,
                1024L, 1, "upload-1", null, Instant.now().minusSeconds(120),
                MediaUploadStatus.UPLOADING, null, null, null, null);
        when(sessions.findExpiredRemoteUploads(50)).thenReturn(List.of(session));
        ObjectStorageProvider provider = provider("local");
        when(providers.require("local")).thenReturn(provider);
        when(providers.recoveryLocationCodes()).thenReturn(List.of("local"));

        reconciler.reconcile();

        verify(provider, never()).abortUpload(session.uploadContext());
        verify(sessions, never()).markRemoteCleanupComplete(sessionId);
    }

    @Test
    void providerLocalOrphanRecoveryRunsForEveryProviderAndToleratesFailures() {
        runDirectlyUnderTheLease();
        when(sessions.findExpiredRemoteUploads(50)).thenReturn(List.of());
        ObjectStorageProvider healthy = provider("pan123");
        ObjectStorageProvider broken = provider("s3");
        doThrow(new IllegalStateException("boom")).when(broken).recoverOrphanedUploads(any(), any());
        when(providers.recoveryLocationCodes()).thenReturn(List.of("disabled-broken", "s3", "pan123"));
        when(providers.require("disabled-broken")).thenThrow(new IllegalStateException("construction failed"));
        when(providers.require("s3")).thenReturn(broken);
        when(providers.require("pan123")).thenReturn(healthy);

        reconciler.reconcile();

        verify(broken).recoverOrphanedUploads(any(), any());
        verify(healthy).recoverOrphanedUploads(any(), any());
        verify(sessions, never()).markRemoteCleanupComplete(any());
    }
}
