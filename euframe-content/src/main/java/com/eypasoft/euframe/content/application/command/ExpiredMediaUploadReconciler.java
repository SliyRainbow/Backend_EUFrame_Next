package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.content.application.port.out.MediaUploadSessionPort;
import com.eypasoft.euframe.content.application.port.out.MediaObjectRegistrationQuery;
import com.eypasoft.euframe.common.service.ScheduledTaskRunner;
import com.eypasoft.euframe.objectstorage.ObjectStorageProvider;
import com.eypasoft.euframe.objectstorage.ObjectStorageProviderRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Provider-neutral reconciler for remote multipart uploads left behind by expired sessions. */
@Slf4j
@Component
public class ExpiredMediaUploadReconciler {
    private final ObjectStorageProviderRegistry providers;
    private final ScheduledTaskRunner taskLock;
    private final MediaObjectRegistrationQuery registrations;

    public ExpiredMediaUploadReconciler(MediaUploadSessionPort sessions, ObjectStorageProviderRegistry providers,
                                        ScheduledTaskRunner taskLock, MediaObjectRegistrationQuery registrations) {
        this.providers = providers;
        this.taskLock = taskLock;
        this.registrations = registrations;
    }

    @Scheduled(cron = "${app.content.media-upload.orphan-cleanup-cron:0 */5 * * * *}")
    public void reconcile() {
        taskLock.tryRun("content:expired-upload-reconcile", java.time.Duration.ofMinutes(10), () -> reconcileBatch());
    }

    private void reconcileBatch() {
        // Session cleanup belongs exclusively to durable work. Provider journals
        // are reconciled only after the owning database confirms they are abandoned.
        recoverProviderLocalOrphans();
    }

    /** 进程崩溃遗留的本地恢复状态（如 123pan 孤儿日志）不体现在数据库会话里，按 provider 逐个兜底。 */
    private void recoverProviderLocalOrphans() {
        for (String location : providers.recoveryLocationCodes()) {
            try {
                ObjectStorageProvider provider = providers.require(location);
                provider.recoverOrphanedUploads(objectId -> registrations.isRegistered(location, objectId),
                        uploadId -> registrations.isUploadAbandoned(location, uploadId));
            } catch (RuntimeException exception) {
                log.warn("Storage orphan recovery pending location={} exceptionType={}",
                        location, exception.getClass().getSimpleName());
            }
        }
    }
}
