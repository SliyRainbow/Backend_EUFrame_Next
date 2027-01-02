package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.UploadCategory;
import com.eypasoft.euframe.common.model.UploadPolicy;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.content.application.port.in.MediaUploadUseCase;
import com.eypasoft.euframe.content.application.port.out.MediaUploadSessionPort;
import com.eypasoft.euframe.content.application.port.out.MediaUploadWorkPort;
import com.eypasoft.euframe.content.api.model.MediaKind;
import com.eypasoft.euframe.content.domain.model.MediaUploadStatus;
import com.eypasoft.euframe.content.domain.model.UploadPurpose;
import com.eypasoft.euframe.objectstorage.CompletedObject;
import com.eypasoft.euframe.objectstorage.InitiatedUpload;
import com.eypasoft.euframe.objectstorage.ObjectStorageProvider;
import com.eypasoft.euframe.objectstorage.ObjectStat;
import com.eypasoft.euframe.objectstorage.ObjectStorageProviderRegistry;
import com.eypasoft.euframe.objectstorage.ProviderDescriptor;
import com.eypasoft.euframe.objectstorage.StorageCapability;
import com.eypasoft.euframe.objectstorage.StorageConstraints;
import com.eypasoft.euframe.objectstorage.StorageObjectRef;
import com.eypasoft.euframe.objectstorage.StoredPart;
import com.eypasoft.euframe.objectstorage.UploadStrategy;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.ByteArrayInputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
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

    @Test
    void providerJournalFailureAfterCommitCannotDeleteRegisteredMedia() {
        var sessions = mock(MediaUploadSessionPort.class);
        var storage = mockStorage(UploadStrategy.PROXY_MULTIPART);
        var id = UUID.randomUUID();
        var session = uploading(id, UploadStrategy.PROXY_MULTIPART);
        when(sessions.get(id, 9)).thenReturn(session);
        var object = new StorageObjectRef(session.storageKey(), "55");
        when(storage.completeUpload(any())).thenReturn(new CompletedObject(object, MP4.length, "etag"));
        when(storage.openObjectForInspection(any())).thenReturn(new ByteArrayInputStream(MP4));
        when(sessions.complete(eq(id), eq(9L), any())).thenReturn(55L);
        org.mockito.Mockito.doThrow(new IllegalStateException("journal unavailable")).when(storage).confirmRegistration(object);
        assertEquals("55", service(sessions, registry(storage)).complete(id, 9).assetId());
        verify(storage, org.mockito.Mockito.never()).deleteObject(any());
        verify(sessions, org.mockito.Mockito.never()).fail(any(), org.mockito.ArgumentMatchers.anyLong(), any(), any());
    }

    @Test
    void competingCompletionPreventsDestructiveFailureCleanup() {
        var sessions = mock(MediaUploadSessionPort.class);
        var storage = mockStorage(UploadStrategy.PROXY_MULTIPART);
        var id = UUID.randomUUID();
        var session = uploading(id, UploadStrategy.PROXY_MULTIPART);
        when(sessions.get(id, 9)).thenReturn(session);
        when(storage.completeUpload(any())).thenReturn(new CompletedObject(
                new StorageObjectRef(session.storageKey(), "55"), MP4.length, "etag"));
        when(storage.openObjectForInspection(any())).thenThrow(new IllegalStateException("inspection failed"));
        assertThrows(BusinessException.class, () -> service(sessions, registry(storage)).complete(id, 9));
        verify(storage, org.mockito.Mockito.never()).deleteObject(any());
    }

    private static final Instant NOW = Instant.parse("2026-07-19T00:00:00Z");
    private static final byte[] MP4 = new byte[]{0, 0, 0, 12, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm'};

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
        assertEquals("s3", newSession.getValue().storageLocationCode());
        assertEquals(requestId, newSession.getValue().idempotencyKey());
        assertEquals(3, limits.getValue().maxActiveSessions());
        assertEquals(UploadStrategy.DIRECT_MULTIPART, result.strategy());
        assertEquals(sessionId.getClass(), result.sessionId().getClass());
    }

    /** 类型按扩展名定：浏览器给 .lrc 报的 octet-stream 不影响，内容完成时再按文件头核 */
    @Test
    void recordsTheCanonicalTypeOfTheExtensionInsteadOfTheBrowserType() {
        MediaUploadSessionPort sessions = mock(MediaUploadSessionPort.class);
        ObjectStorageProvider storage = mockStorage(UploadStrategy.PROXY_MULTIPART);
        when(sessions.create(any(), any())).thenAnswer(invocation -> {
            MediaUploadSessionPort.NewSession created = invocation.getArgument(0);
            return new MediaUploadSessionPort.CreatedSession(sessionView(
                    created.sessionId(), created, MediaUploadStatus.CREATED, null, null, null, null), true);
        });

        service(sessions, registry(storage)).createSession(9, UUID.randomUUID(), new MediaUploadUseCase.CreateUploadSession(
                MediaKind.LYRICS, "Song.LRC", "application/octet-stream", 120));

        ArgumentCaptor<MediaUploadSessionPort.NewSession> created = ArgumentCaptor.forClass(MediaUploadSessionPort.NewSession.class);
        verify(sessions).create(created.capture(), any());
        assertEquals("text/plain", created.getValue().expectedMimeType());
        assertEquals(true, created.getValue().storageKey().endsWith(".lrc"));
    }

    @Test
    void appliesTheFormatsAndSizeLimitFromTheUploadSettings() {
        MediaUploadSessionPort sessions = mock(MediaUploadSessionPort.class);
        MediaUploadService service = service(sessions, registry(mockStorage(UploadStrategy.PROXY_MULTIPART)), new UploadPolicy(Map.of(
                UploadCategory.IMAGE, new UploadPolicy.Rule(List.of("png"), 1024 * 1024))));

        assertEquals("不支持上传 .jpg 文件，这里可以上传：png",
                rejected(service, MediaKind.IMAGE, "cover.jpg", 10));
        assertEquals("文件缺少扩展名，这里可以上传：png",
                rejected(service, MediaKind.IMAGE, "cover", 10));
        assertEquals("文件超过 1 MB 的上限",
                rejected(service, MediaKind.IMAGE, "cover.png", 1024 * 1024 + 1));
        verify(sessions, org.mockito.Mockito.never()).create(any(), any());
    }

    @Test
    void replayedSessionsCannotUseAnAllowedRequestToBypassTheirOriginalCategoryRules() {
        MediaUploadSessionPort sessions = mock(MediaUploadSessionPort.class);
        when(sessions.create(any(), any())).thenReturn(new MediaUploadSessionPort.CreatedSession(
                uploading(UUID.randomUUID(), UploadStrategy.DIRECT_MULTIPART), true));
        MediaUploadService service = service(sessions, registry(mockStorage(UploadStrategy.DIRECT_MULTIPART)),
                new UploadPolicy(Map.of(UploadCategory.VIDEO, new UploadPolicy.Rule(List.of(), 1024))));

        assertEquals("站点暂未开放这类文件的上传", rejected(service, MediaKind.IMAGE, "cover.png", 10));
    }

    @Test
    void defaultVideoPolicyAcceptsExactlyFiveGibButNotOneByteMore() {
        long fiveGib = 5L * 1024 * 1024 * 1024;
        MediaUploadSessionPort sessions = mock(MediaUploadSessionPort.class);
        when(sessions.create(any(), any())).thenAnswer(invocation -> {
            MediaUploadSessionPort.NewSession created = invocation.getArgument(0);
            return new MediaUploadSessionPort.CreatedSession(sessionView(
                    created.sessionId(), created, MediaUploadStatus.CREATED, null, null, null, null), true);
        });
        MediaUploadService service = service(sessions, registry(mockStorage(UploadStrategy.DIRECT_MULTIPART)));

        var result = service.createSession(9, UUID.randomUUID(), new MediaUploadUseCase.CreateUploadSession(
                MediaKind.VIDEO, "video.mp4", "video/mp4", fiveGib));

        assertEquals(fiveGib, result.expectedSize());
        assertEquals("文件超过 5 GB 的上限", rejected(service, MediaKind.VIDEO, "video.mp4", fiveGib + 1));
    }

    @Test
    void refusesClosedCategoriesAndKindsWithoutAnUploadEntry() {
        MediaUploadSessionPort sessions = mock(MediaUploadSessionPort.class);
        MediaUploadService service = service(sessions, registry(mockStorage(UploadStrategy.PROXY_MULTIPART)), new UploadPolicy(Map.of(
                UploadCategory.ARCHIVE, new UploadPolicy.Rule(List.of(), 1024 * 1024))));

        assertEquals("站点暂未开放这类文件的上传", rejected(service, MediaKind.ARCHIVE, "game.zip", 10));
        assertEquals("当前上传接口暂不支持该媒体类型", rejected(service, MediaKind.OTHER, "manual.pdf", 10));
        verify(sessions, org.mockito.Mockito.never()).create(any(), any());
    }

    @Test
    void siteImagesShareTheImageLimitAndCarryTheirPurpose() {
        MediaUploadSessionPort sessions = mock(MediaUploadSessionPort.class);
        when(sessions.create(any(), any())).thenAnswer(invocation -> {
            MediaUploadSessionPort.NewSession created = invocation.getArgument(0);
            return new MediaUploadSessionPort.CreatedSession(sessionView(
                    created.sessionId(), created, MediaUploadStatus.CREATED, null, null, null, null), true);
        });
        long oneGib = 1024L * 1024 * 1024;
        MediaUploadService service = service(sessions, registry(mockStorage(UploadStrategy.PROXY_MULTIPART)), new UploadPolicy(Map.of(
                UploadCategory.IMAGE, new UploadPolicy.Rule(List.of("png"), oneGib))));

        assertEquals("文件超过 1 GB 的上限",
                rejected(service, MediaKind.IMAGE, "avatar.png", oneGib + 1, UploadPurpose.PUBLIC_IMAGE));
        assertEquals("文件超过 1 GB 的上限",
                rejected(service, MediaKind.IMAGE, "cover.png", oneGib + 1));
        assertEquals("这里只能上传图片",
                rejected(service, MediaKind.VIDEO, "avatar.mp4", 10, UploadPurpose.PRIVATE_IMAGE));
        verify(sessions, org.mockito.Mockito.never()).create(any(), any());

        service.createSession(9, UUID.randomUUID(), new MediaUploadUseCase.CreateUploadSession(
                MediaKind.IMAGE, "avatar.png", "image/png", oneGib, UploadPurpose.PUBLIC_IMAGE));
        service.createSession(9, UUID.randomUUID(), new MediaUploadUseCase.CreateUploadSession(
                MediaKind.IMAGE, "cover.png", "image/png", oneGib));

        ArgumentCaptor<MediaUploadSessionPort.NewSession> created = ArgumentCaptor.forClass(MediaUploadSessionPort.NewSession.class);
        verify(sessions, org.mockito.Mockito.times(2)).create(created.capture(), any());
        assertEquals(UploadPurpose.PUBLIC_IMAGE, created.getAllValues().get(0).purpose());
        assertEquals(UploadPurpose.WORK, created.getAllValues().get(1).purpose());
    }

    @Test
    void blockedApkSuffixesCannotBypassTheRuleWithCaseOrABrowserImageMimeType() {
        MediaUploadSessionPort sessions = mock(MediaUploadSessionPort.class);
        ObjectStorageProviderRegistry providers = mock(ObjectStorageProviderRegistry.class);
        MediaUploadService service = service(sessions, providers, new UploadPolicy(Map.of(
                UploadCategory.ARCHIVE, new UploadPolicy.Rule(List.of("zip", "7z", "rar"), 1024 * 1024))));

        for (String name : List.of("game.apk", "game.APK", "picture.png.apk")) {
            assertThrows(BusinessException.class, () -> service.createSession(9, UUID.randomUUID(),
                    new MediaUploadUseCase.CreateUploadSession(MediaKind.ARCHIVE, name, "image/png", 128)));
        }
        org.mockito.Mockito.verifyNoInteractions(sessions, providers);
    }

    private static String rejected(MediaUploadService service, MediaKind kind, String filename, long byteSize) {
        return assertThrows(BusinessException.class, () -> service.createSession(9, UUID.randomUUID(),
                new MediaUploadUseCase.CreateUploadSession(kind, filename, "application/octet-stream", byteSize))).getMessage();
    }

    private static String rejected(MediaUploadService service, MediaKind kind, String filename, long byteSize,
                                   UploadPurpose purpose) {
        return assertThrows(BusinessException.class, () -> service.createSession(9, UUID.randomUUID(),
                new MediaUploadUseCase.CreateUploadSession(kind, filename, "application/octet-stream", byteSize, purpose)))
                .getMessage();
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
        when(sessions.complete(eq(id), eq(9L), any())).thenReturn(55L);

        MediaUploadService service = service(sessions, registry(storage));
        var result = service.complete(id, 9);

        assertEquals("55", result.assetId());
        assertEquals(MediaUploadStatus.COMPLETED, result.status());
        verify(storage, org.mockito.Mockito.never()).confirmRegistration(any()); // durable CONFIRM work owns journal cleanup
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

    @Test
    void concurrentCompletionWithoutAnAssetReturnsProgressWithoutRepeatingStorageWork() {
        UUID id = UUID.randomUUID();
        MediaUploadSessionPort sessions = mock(MediaUploadSessionPort.class);
        var waiting = new MediaUploadSessionPort.SessionView(id, 9, "s3", "bucket", "content/9/file.mp4", "file.mp4",
                MediaKind.VIDEO, "video/mp4", MP4.length, NOW.plusSeconds(60), UploadStrategy.DIRECT_MULTIPART,
                (long) MP4.length, 1, "upload-id", null, NOW, MediaUploadStatus.COMPLETING, null, null, null, null);
        when(sessions.get(id, 9)).thenReturn(waiting);
        var work = mock(com.eypasoft.euframe.content.application.port.out.MediaUploadWorkPort.class);
        when(work.beginCompletion(id, 9)).thenReturn(Optional.empty());
        var worker = mock(MediaUploadWorker.class);
        var providers = mock(ObjectStorageProviderRegistry.class);
        var service = new MediaUploadService(sessions, providers, work, worker, mock(MediaUploadLeaseGuard.class),
                mock(MediaUploadPolicyValidator.class), Duration.ofHours(24), Clock.fixed(NOW, ZoneOffset.UTC),
                3, 20L * 1024 * 1024 * 1024);

        var result = service.complete(id, 9);

        assertEquals(MediaUploadStatus.COMPLETING, result.status());
        org.junit.jupiter.api.Assertions.assertNull(result.assetId());
        org.mockito.Mockito.verifyNoInteractions(worker, providers);
    }

    @Test
    void listPartsSkipsReplacePartsWhenProviderDoesNotSupportListParts() {
        UUID id = UUID.randomUUID();
        MediaUploadSessionPort sessions = mock(MediaUploadSessionPort.class);
        MediaUploadSessionPort.SessionView session = uploading(id, UploadStrategy.PROXY_MULTIPART);
        when(sessions.get(id, 9)).thenReturn(session);
        List<StoredPart> recorded = List.of(new StoredPart(1, MP4.length, "etag-1", NOW));
        when(sessions.listRecordedParts(id, 9)).thenReturn(recorded);

        ObjectStorageProvider storage = mockStorage(UploadStrategy.PROXY_MULTIPART, Set.of(StorageCapability.LOCAL_BYTES));
        MediaUploadWorkPort work = mock(MediaUploadWorkPort.class);
        MediaUploadWorkPort.PartLease operation = new MediaUploadWorkPort.PartLease(id, 9, "list", UUID.randomUUID());
        when(work.beginPart(id, 9, "list")).thenReturn(operation);
        when(work.renewPart(eq(operation), any())).thenReturn(true);

        MediaUploadService service = serviceWithWork(sessions, registry(storage), work);

        List<MediaUploadUseCase.UploadedPart> result = service.listParts(id, 9);

        assertEquals(1, result.size());
        assertEquals(1, result.getFirst().partNumber());
        assertEquals("etag-1", result.getFirst().etag());
        verify(sessions).listRecordedParts(id, 9);
        verify(storage, org.mockito.Mockito.never()).listParts(any());
        verify(work, org.mockito.Mockito.never()).replaceParts(any(), any());
        verify(work).endPart(operation);
    }

    @Test
    void listPartsReplacesRecordedPartsWhenProviderSupportsListParts() {
        UUID id = UUID.randomUUID();
        MediaUploadSessionPort sessions = mock(MediaUploadSessionPort.class);
        MediaUploadSessionPort.SessionView session = uploading(id, UploadStrategy.DIRECT_MULTIPART);
        when(sessions.get(id, 9)).thenReturn(session);

        ObjectStorageProvider storage = mockStorage(UploadStrategy.DIRECT_MULTIPART);
        List<StoredPart> remoteParts = List.of(new StoredPart(1, MP4.length, "etag-remote", NOW));
        when(storage.listParts(session.uploadContext())).thenReturn(remoteParts);

        MediaUploadWorkPort work = mock(MediaUploadWorkPort.class);
        MediaUploadWorkPort.PartLease operation = new MediaUploadWorkPort.PartLease(id, 9, "list", UUID.randomUUID());
        when(work.beginPart(id, 9, "list")).thenReturn(operation);
        when(work.renewPart(eq(operation), any())).thenReturn(true);

        MediaUploadService service = serviceWithWork(sessions, registry(storage), work);

        List<MediaUploadUseCase.UploadedPart> result = service.listParts(id, 9);

        assertEquals(1, result.size());
        assertEquals("etag-remote", result.getFirst().etag());
        verify(storage).listParts(session.uploadContext());
        verify(sessions, org.mockito.Mockito.never()).listRecordedParts(id, 9);
        verify(work).replaceParts(operation, remoteParts);
        verify(work).endPart(operation);
    }

    private MediaUploadService service(
            MediaUploadSessionPort sessions,
            ObjectStorageProviderRegistry storageProviders
    ) {
        return service(sessions, storageProviders, UploadPolicy.defaults());
    }

    private MediaUploadService service(
            MediaUploadSessionPort sessions,
            ObjectStorageProviderRegistry storageProviders,
            UploadPolicy policy
    ) {
        RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
        when(settings.uploadPolicy()).thenReturn(policy);
        var uploadPolicy = new MediaUploadPolicyValidator(settings);
        var work = mock(com.eypasoft.euframe.content.application.port.out.MediaUploadWorkPort.class);
        when(work.beginCompletion(any(), org.mockito.ArgumentMatchers.anyLong())).thenAnswer(call -> Optional.of(
                new com.eypasoft.euframe.content.application.port.out.MediaUploadWorkPort.Work(call.getArgument(0), call.getArgument(1),
                        com.eypasoft.euframe.content.application.port.out.MediaUploadWorkPort.Action.COMPLETE, UUID.randomUUID(), null)));
        when(work.renewWork(any(), any())).thenReturn(true);
        when(work.registerAsset(any(), any())).thenAnswer(call -> {
            var claim = call.getArgument(0, com.eypasoft.euframe.content.application.port.out.MediaUploadWorkPort.Work.class);
            return sessions.complete(claim.sessionId(), claim.ownerId(), call.getArgument(1));
        });
        var leases = new MediaUploadLeaseGuard(work);
        var worker = new MediaUploadWorker(sessions, work, storageProviders, leases,
                new UploadedMediaInspector(), uploadPolicy);
        return new MediaUploadService(
                sessions,
                storageProviders,
                work, worker, leases,
                uploadPolicy,
                Duration.ofMinutes(30),
                Clock.fixed(NOW, ZoneOffset.UTC),
                3,
                20L * 1024 * 1024 * 1024
        );
    }

    private MediaUploadService serviceWithWork(
            MediaUploadSessionPort sessions,
            ObjectStorageProviderRegistry storageProviders,
            MediaUploadWorkPort work
    ) {
        RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
        when(settings.uploadPolicy()).thenReturn(UploadPolicy.defaults());
        var uploadPolicy = new MediaUploadPolicyValidator(settings);
        var leases = new MediaUploadLeaseGuard(work);
        var worker = new MediaUploadWorker(sessions, work, storageProviders, leases,
                new UploadedMediaInspector(), uploadPolicy);
        return new MediaUploadService(
                sessions,
                storageProviders,
                work, worker, leases,
                uploadPolicy,
                Duration.ofMinutes(30),
                Clock.fixed(NOW, ZoneOffset.UTC),
                3,
                20L * 1024 * 1024 * 1024
        );
    }

    private ObjectStorageProvider mockStorage(UploadStrategy strategy) {
        Set<StorageCapability> capabilities = strategy == UploadStrategy.DIRECT_MULTIPART
                ? Set.of(StorageCapability.BROWSER_DIRECT_UPLOAD, StorageCapability.BOUNDED_PREFIX_READ, StorageCapability.LIST_PARTS)
                : Set.of(StorageCapability.LOCAL_BYTES, StorageCapability.LIST_PARTS);
        return mockStorage(strategy, capabilities);
    }

    private ObjectStorageProvider mockStorage(UploadStrategy strategy, Set<StorageCapability> capabilities) {
        ObjectStorageProvider storage = mock(ObjectStorageProvider.class);
        when(storage.headObject(any())).thenReturn(Optional.of(new ObjectStat(MP4.length, "video/mp4", "etag", NOW)));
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
                id, session.ownerId(), session.storageLocationCode(), session.bucketName(), session.storageKey(),
                session.originalFilename(), session.mediaKind(), session.expectedMimeType(), session.expectedSize(),
                session.expiresAt(), strategy, partSize, totalParts, providerUploadId,
                session.idempotencyKey(), NOW, status, null, null, null, null, session.purpose()
        );
    }
}
