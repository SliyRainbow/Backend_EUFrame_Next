package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.content.application.port.out.MediaUploadSessionPort;
import com.eypasoft.euframe.common.service.ScheduledTaskRunner;
import com.eypasoft.euframe.objectstorage.ObjectStorageException;
import com.eypasoft.euframe.objectstorage.ObjectStorageProvider;
import com.eypasoft.euframe.objectstorage.ObjectStorageProviderRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Provider-neutral reconciler for remote multipart uploads left behind by expired sessions. */
@Slf4j
@Component
public class ExpiredMediaUploadReconciler {
    private final MediaUploadSessionPort sessions;
    private final ObjectStorageProviderRegistry providers;
    private final ScheduledTaskRunner taskLock;

    public ExpiredMediaUploadReconciler(MediaUploadSessionPort sessions, ObjectStorageProviderRegistry providers,
                                        ScheduledTaskRunner taskLock) {
        this.sessions = sessions;
        this.providers = providers;
        this.taskLock = taskLock;
    }

    @Scheduled(cron = "${app.content.media-upload.orphan-cleanup-cron:0 */5 * * * *}")
    public void reconcile() {
        taskLock.tryRun("content:expired-upload-reconcile", java.time.Duration.ofMinutes(10), () -> reconcileBatch());
    }

    private void reconcileBatch() {
        for (var session : sessions.findExpiredRemoteUploads(50)) {
            try {
                ObjectStorageProvider provider = providers.require(session.storageProvider());
                try {
                    provider.abortUpload(session.uploadContext());
                } catch (ObjectStorageException exception) {
                    if (exception.kind() != ObjectStorageException.ErrorKind.UPLOAD_NOT_FOUND) throw exception;
                }
                sessions.markRemoteCleanupComplete(session.sessionId());
            } catch (RuntimeException exception) {
                // Keep aborted_at null so the next scheduled pass retries. Do not let one vendor
                // outage prevent cleanup of locations backed by other adapters.
                log.warn("Failed to reconcile expired upload {} at storage location {}",
                        session.sessionId(), session.storageProvider(), exception);
            }
        }
        recoverProviderLocalOrphans();
    }

    /** 进程崩溃遗留的本地恢复状态（如 123pan 孤儿日志）不体现在数据库会话里，按 provider 逐个兜底。 */
    private void recoverProviderLocalOrphans() {
        for (ObjectStorageProvider provider : providers.all()) {
            try {
                provider.recoverOrphanedUploads();
            } catch (RuntimeException exception) {
                log.warn("Failed to recover orphaned uploads for storage provider {}",
                        provider.describe().providerId(), exception);
            }
        }
    }
}
