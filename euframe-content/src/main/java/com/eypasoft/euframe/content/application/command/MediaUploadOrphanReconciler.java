package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.content.application.port.out.MediaObjectRegistrationQuery;
import com.eypasoft.euframe.common.service.ScheduledTaskRunner;
import com.eypasoft.euframe.objectstorage.ObjectStorageProvider;
import com.eypasoft.euframe.objectstorage.ObjectStorageProviderRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 根据资产登记与会话状态核对存储提供方的恢复日志，回收进程中断遗留的对象。 */
@Slf4j
@Component
public class MediaUploadOrphanReconciler {
    private final ObjectStorageProviderRegistry providers;
    private final ScheduledTaskRunner taskLock;
    private final MediaObjectRegistrationQuery registrations;

    public MediaUploadOrphanReconciler(ObjectStorageProviderRegistry providers,
                                        ScheduledTaskRunner taskLock, MediaObjectRegistrationQuery registrations) {
        this.providers = providers;
        this.taskLock = taskLock;
        this.registrations = registrations;
    }

    @Scheduled(cron = "${app.content.media-upload.orphan-cleanup-cron:0 */5 * * * *}")
    public void reconcile() {
        taskLock.tryRun("content:expired-upload-reconcile", java.time.Duration.ofMinutes(10), this::recoverProviderLocalOrphans);
    }

    /** 按存储位置处理恢复日志；单个位置失败保留重试机会，并继续处理其他位置。 */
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
