package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.service.ScheduledTaskRunner;
import com.eypasoft.euframe.content.application.port.out.MediaAssetDeletionPort;
import com.eypasoft.euframe.content.domain.model.MediaAsset;
import com.eypasoft.euframe.objectstorage.ObjectStorageProviderRegistry;
import com.eypasoft.euframe.objectstorage.StorageObjectRef;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import java.time.Duration;

/** Durable, bounded cleanup; storage outages never resurrect a deleted library entry. */
@Component
public class MediaAssetDeletionWorker {
    private static final Logger log = LoggerFactory.getLogger(MediaAssetDeletionWorker.class);
    private final MediaAssetDeletionPort deletions;
    private final ObjectStorageProviderRegistry providers;
    private final ScheduledTaskRunner tasks;

    public MediaAssetDeletionWorker(MediaAssetDeletionPort deletions, ObjectStorageProviderRegistry providers,
                                    ScheduledTaskRunner tasks) {
        this.deletions = deletions;
        this.providers = providers;
        this.tasks = tasks;
    }

    @Scheduled(fixedDelayString = "${app.content.media-library.cleanup-delay-ms:30000}")
    public void clean() {
        tasks.tryRun("content:media-asset-deletion", Duration.ofMinutes(10), () -> {
            for (var deletion : deletions.pending(20)) {
                try {
                    if (!MediaAsset.EXTERNAL_LINK_LOCATION.equals(deletion.locationCode())) {
                        providers.require(deletion.locationCode()).deleteObject(
                                new StorageObjectRef(deletion.storageKey(), deletion.providerObjectId()));
                    }
                    deletions.complete(deletion.assetId());
                } catch (RuntimeException error) {
                    deletions.retry(deletion.assetId());
                    log.warn("Media removal pending assetId={} exceptionType={}", deletion.assetId(), error.getClass().getSimpleName());
                }
            }
        });
    }
}
