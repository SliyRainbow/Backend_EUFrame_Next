package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.port.in.MediaUploadUseCase;
import com.eypasoft.euframe.content.application.port.out.MediaMalwareScanner;
import com.eypasoft.euframe.content.application.port.out.MediaUploadSessionPort;
import com.eypasoft.euframe.content.domain.model.MediaKind;
import com.eypasoft.euframe.content.domain.model.MediaUploadStatus;
import com.eypasoft.euframe.objectstorage.CompletedObject;
import com.eypasoft.euframe.objectstorage.InitiatedUpload;
import com.eypasoft.euframe.objectstorage.ObjectStorageProvider;
import com.eypasoft.euframe.objectstorage.ObjectStorageProviderRegistry;
import com.eypasoft.euframe.objectstorage.ProviderDescriptor;
import com.eypasoft.euframe.objectstorage.StorageCapability;
import com.eypasoft.euframe.objectstorage.StorageConstraints;
import com.eypasoft.euframe.objectstorage.StorageObjectRef;
import com.eypasoft.euframe.objectstorage.StoredPart;
import com.eypasoft.euframe.objectstorage.UploadStrategy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.io.ByteArrayInputStream;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MediaUploadServiceTest {

    private static final Instant NOW = Instant.parse("2026-07-19T00:00:00Z");
    private static final byte[] MP4 = new byte[]{0, 0, 0, 12, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm'};

    @TempDir
    Path tempDir;

    @Test
    void createsServerOwnedMultipartSessionWithIdempotencyKey() {
        MediaUploadSessionPort sessions = mock(MediaUploadSessionPort.class);
        ObjectStorageProvider storage = mockStorage(UploadStrategy.DIRECT_MULTIPART);
        UUID requestId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        when(sessions.create(any(), any())).thenAnswer(invocation -> {
            MediaUploadSessionPort.NewSession created = invocation.getArgument(0);
            return new MediaUploadSessionPort.CreatedSession(sessionView(
                    created.sessionId(), created, MediaUploadStatus.CREATED, null, null, null, null), false);
        });
        when(storage.initiateUpload(any())).thenReturn(
                new InitiatedUpload("upload-1", new StorageConstraints.PartLayout(5 * 1024 * 1024, 1)));
        when(sessions.markUploading(any(), eq(9L), eq(UploadStrategy.DIRECT_MULTIPART), any()))
                .thenAnswer(invocation -> {
                    UUID id = invocation.getArgument(0);
                    return new MediaUploadSessionPort.SessionView(
                            id, 9, "s3", "bucket", "content/9/file.mp4", "episode.mp4", MediaKind.VIDEO,
                            "video/mp4", 12, NOW.plusSeconds(1800), UploadStrategy.DIRECT_MULTIPART,
                            5L * 1024 * 1024, 1, "upload-1", requestId, NOW,
                            MediaUploadStatus.UPLOADING, null, null, null, null);
                });

        MediaUploadService service = service(sessions, registry(storage));
        var result = service.createSession(9, requestId, new MediaUploadUseCase.CreateUploadSession(
                MediaKind.VIDEO, "episode.mp4", "video/mp4", 12));

        ArgumentCaptor<MediaUploadSessionPort.NewSession> newSession =
                ArgumentCaptor.forClass(MediaUploadSessionPort.NewSession.class);
        ArgumentCaptor<MediaUploadSessionPort.UploadLimits> limits =
                ArgumentCaptor.forClass(MediaUploadSessionPort.UploadLimits.class);
        verify(sessions).create(newSession.capture(), limits.capture());
        assertEquals(9, newSession.getValue().ownerId());
        assertEquals("s3", newSession.getValue().storageProvider());
        assertEquals(requestId, newSession.getValue().idempotencyKey());
        assertEquals(3, limits.getValue().maxActiveSessions());
        assertEquals(UploadStrategy.DIRECT_MULTIPART, result.strategy());
        assertEquals(sessionId.getClass(), result.sessionId().getClass());
    }

    @Test
    void completesProviderObjectOnlyAfterInspectionAndRegistration() {
        MediaUploadSessionPort sessions = mock(MediaUploadSessionPort.class);
        ObjectStorageProvider storage = mockStorage(UploadStrategy.PROXY_MULTIPART);
        UUID id = UUID.randomUUID();
        MediaUploadSessionPort.SessionView uploading = uploading(id, UploadStrategy.PROXY_MULTIPART);
        when(sessions.get(id, 9)).thenReturn(uploading);
        when(storage.completeUpload(uploading.uploadContext())).thenReturn(
                new CompletedObject(new StorageObjectRef(uploading.storageKey(), "object-55"), MP4.length, "etag"));
        when(storage.openObjectForInspection(any())).thenReturn(new ByteArrayInputStream(MP4));
        when(sessions.markUploaded(id, 9)).thenReturn(new MediaUploadSessionPort.SessionView(
                id, 9, uploading.storageProvider(), uploading.bucketName(), uploading.storageKey(),
                uploading.originalFilename(), uploading.mediaKind(), uploading.expectedMimeType(), uploading.expectedSize(),
                uploading.expiresAt(), uploading.uploadStrategy(), uploading.partSize(), uploading.totalParts(),
                uploading.providerUploadId(), uploading.idempotencyKey(), NOW, MediaUploadStatus.UPLOADED,
                null, null, null, null));
        when(sessions.complete(eq(id), eq(9L), any())).thenReturn(55L);

        MediaUploadService service = service(sessions, registry(storage));
        var result = service.complete(id, 9);

        assertEquals("55", result.assetId());
        assertEquals(MediaUploadStatus.COMPLETED, result.status());
        verify(storage).confirmRegistration(new StorageObjectRef(uploading.storageKey(), "object-55"));
    }

    @Test
    void rejectsProxyPartWithWrongContentTypeBeforeProviderCall() {
        MediaUploadSessionPort sessions = mock(MediaUploadSessionPort.class);
        ObjectStorageProvider storage = mockStorage(UploadStrategy.PROXY_MULTIPART);
        UUID id = UUID.randomUUID();
        when(sessions.get(id, 9)).thenReturn(uploading(id, UploadStrategy.PROXY_MULTIPART));
        MediaUploadService service = service(sessions, registry(storage));

        assertThrows(BusinessException.class, () -> service.uploadProxyPart(
                id, 9, 1, "image/png", MP4.length, new ByteArrayInputStream(MP4)));
    }

    private MediaUploadService service(
            MediaUploadSessionPort sessions,
            ObjectStorageProviderRegistry storageProviders
    ) {
        return new MediaUploadService(
                sessions,
                storageProviders,
                MediaMalwareScanner.disabled(),
                Duration.ofMinutes(30),
                Clock.fixed(NOW, ZoneOffset.UTC),
                3,
                20L * 1024 * 1024 * 1024,
                tempDir
        );
    }

    private ObjectStorageProvider mockStorage(UploadStrategy strategy) {
        ObjectStorageProvider storage = mock(ObjectStorageProvider.class);
        Set<StorageCapability> capabilities = strategy == UploadStrategy.DIRECT_MULTIPART
                ? Set.of(StorageCapability.BROWSER_DIRECT_UPLOAD, StorageCapability.LIST_PARTS)
                : Set.of(StorageCapability.LIST_PARTS);
        when(storage.describe()).thenReturn(new ProviderDescriptor(
                strategy == UploadStrategy.DIRECT_MULTIPART ? "s3" : "local",
                strategy == UploadStrategy.DIRECT_MULTIPART ? "bucket" : "",
                strategy,
                capabilities,
                new StorageConstraints(
                        1024 * 1024, 1, 1024 * 1024, 1024, 10000,
                        Duration.ofMinutes(15), Duration.ofHours(1))
        ));
        return storage;
    }

    private ObjectStorageProviderRegistry registry(ObjectStorageProvider storage) {
        ObjectStorageProviderRegistry registry = mock(ObjectStorageProviderRegistry.class);
        when(registry.active()).thenReturn(storage);
        when(registry.require(any())).thenReturn(storage);
        return registry;
    }

    private MediaUploadSessionPort.SessionView uploading(UUID id, UploadStrategy strategy) {
        return new MediaUploadSessionPort.SessionView(
                id, 9, strategy == UploadStrategy.DIRECT_MULTIPART ? "s3" : "local",
                strategy == UploadStrategy.DIRECT_MULTIPART ? "bucket" : "",
                "content/9/file.mp4", "file.mp4", MediaKind.VIDEO, "video/mp4", MP4.length,
                NOW.plusSeconds(60), strategy, (long) MP4.length, 1, "upload-1", UUID.randomUUID(), NOW,
                MediaUploadStatus.UPLOADING, null, null, null, null
        );
    }

    private MediaUploadSessionPort.SessionView sessionView(
            UUID id,
            MediaUploadSessionPort.NewSession session,
            MediaUploadStatus status,
            UploadStrategy strategy,
            Long partSize,
            Integer totalParts,
            String providerUploadId
    ) {
        return new MediaUploadSessionPort.SessionView(
                id, session.ownerId(), session.storageProvider(), session.bucketName(), session.storageKey(),
                session.originalFilename(), session.mediaKind(), session.expectedMimeType(), session.expectedSize(),
                session.expiresAt(), strategy, partSize, totalParts, providerUploadId,
                session.idempotencyKey(), NOW, status, null, null, null, null
        );
    }
}
