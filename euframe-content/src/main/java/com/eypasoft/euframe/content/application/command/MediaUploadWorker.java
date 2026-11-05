package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.content.application.port.in.MediaUploadUseCase.CompletionResult;
import com.eypasoft.euframe.content.application.port.out.MediaUploadSessionPort;
import com.eypasoft.euframe.content.application.port.out.MediaUploadWorkPort;
import com.eypasoft.euframe.content.domain.model.MediaUploadStatus;
import com.eypasoft.euframe.objectstorage.InitiateUploadCommand;
import com.eypasoft.euframe.objectstorage.ObjectStorageException;
import com.eypasoft.euframe.objectstorage.ObjectStorageProviderRegistry;
import com.eypasoft.euframe.objectstorage.StorageObjectRef;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Set;

/** Same completion pipeline for foreground requests and work recovered after a process failure. */
@Component
public class MediaUploadWorker {
    private static final Logger log = LoggerFactory.getLogger(MediaUploadWorker.class);
    private static final Set<MediaUploadStatus> TERMINAL =
            Set.of(MediaUploadStatus.ABORTED, MediaUploadStatus.EXPIRED, MediaUploadStatus.FAILED);
    private final MediaUploadSessionPort sessions;
    private final MediaUploadWorkPort work;
    private final ObjectStorageProviderRegistry providers;
    private final MediaUploadLeaseGuard leases;
    private final UploadedMediaInspector inspector;
    private final MediaUploadPolicyValidator uploadPolicy;

    public MediaUploadWorker(MediaUploadSessionPort sessions, MediaUploadWorkPort work,
                             ObjectStorageProviderRegistry providers, MediaUploadLeaseGuard leases,
                             UploadedMediaInspector inspector, MediaUploadPolicyValidator uploadPolicy) {
        this.sessions = sessions;
        this.work = work;
        this.providers = providers;
        this.leases = leases;
        this.inspector = inspector;
        this.uploadPolicy = uploadPolicy;
    }

    public CompletionResult complete(MediaUploadWorkPort.Work claim) {
        try (var lease = leases.watch(claim)) {
            var session = sessions.get(claim.sessionId(), claim.ownerId());
            uploadPolicy.validate(session);
            var provider = providers.require(session.storageLocationCode());
            lease.check();
            var object = claim.providerObjectId() == null ? provider.completeUpload(session.uploadContext()).object()
                    : new StorageObjectRef(session.storageKey(), claim.providerObjectId());
            lease.check();
            work.rememberObject(claim, object.providerObjectId());
            var inspected = inspector.inspect(provider, session, object);
            lease.check();
            uploadPolicy.validate(session);
            long assetId = work.registerAsset(claim, inspected);
            return new CompletionResult(session.sessionId(), MediaUploadStatus.COMPLETED, Long.toString(assetId),
                    inspected.sha256(), inspected.mimeType(), inspected.byteSize());
        } catch (RuntimeException failure) {
            if (failure instanceof ObjectStorageException storage && storage.kind() == ObjectStorageException.ErrorKind.PARTS_INCONSISTENT) {
                work.resumeUploading(claim);
                throw new BusinessException(409, "上传分片不完整或大小不一致");
            }
            if (failure instanceof BusinessException validation && Integer.valueOf(400).equals(validation.getCode())) work.reject(claim, "CONTENT_REJECTED");
            else work.retry(claim, "PROCESSING_UNAVAILABLE");
            throw failure instanceof BusinessException ? failure : new BusinessException(503, "媒体处理暂不可用，已保留恢复任务");
        }
    }

    @Scheduled(fixedDelayString = "${app.content.media-upload.work-delay-ms:5000}", scheduler = "mediaUploadScheduler")
    public void recover() {
        work.enqueueExpired(50);
        for (int index = 0; index < 2; index++) {
            var claims = work.claim(1);
            if (claims.isEmpty()) return;
            var claim = claims.getFirst();
            try {
                if (claim.action() == MediaUploadWorkPort.Action.COMPLETE) complete(claim);
                else cleanup(claim);
            } catch (RuntimeException failure) {
                log.warn("Media work pending session={} action={} exceptionType={}", claim.sessionId(), claim.action(), failure.getClass().getSimpleName());
            }
        }
    }

    private void cleanup(MediaUploadWorkPort.Work claim) {
        try (var lease = leases.watch(claim)) {
            var session = sessions.get(claim.sessionId(), claim.ownerId());
            var provider = providers.require(session.storageLocationCode());
            lease.check();
            if (session.status() == MediaUploadStatus.COMPLETED) {
                provider.confirmRegistration(new StorageObjectRef(session.storageKey(), claim.providerObjectId()));
            } else {
                if (!TERMINAL.contains(session.status())) throw new IllegalStateException("Cleanup requires terminal upload");
                if (session.providerUploadId() != null) {
                    provider.cleanupUpload(session.uploadContext(), claim.providerObjectId());
                } else {
                    provider.cleanupUninitializedUpload(new InitiateUploadCommand(session.storageKey(),
                            session.expectedSize(), session.expectedMimeType(), session.originalFilename()));
                }
            }
            lease.check();
            work.finish(claim);
        } catch (RuntimeException failure) {
            work.retry(claim, "CLEANUP_UNAVAILABLE");
            throw failure;
        }
    }
}
