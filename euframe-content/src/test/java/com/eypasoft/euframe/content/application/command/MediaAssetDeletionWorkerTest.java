package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.service.ScheduledTaskRunner;
import com.eypasoft.euframe.content.application.port.out.MediaAssetDeletionPort;
import com.eypasoft.euframe.content.application.port.out.MediaAssetDeletionPort.PendingDeletion;
import com.eypasoft.euframe.content.domain.model.MediaAsset;
import com.eypasoft.euframe.objectstorage.ObjectStorageProvider;
import com.eypasoft.euframe.objectstorage.ObjectStorageProviderRegistry;
import com.eypasoft.euframe.objectstorage.StorageObjectRef;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MediaAssetDeletionWorkerTest {
    @Test
    void retriesStorageFailuresContinuesTheBatchAndNeverDeletesLegacyRemoteFiles() {
        var deletions = mock(MediaAssetDeletionPort.class);
        var providers = mock(ObjectStorageProviderRegistry.class);
        var storage = mock(ObjectStorageProvider.class);
        var tasks = mock(ScheduledTaskRunner.class);
        when(tasks.tryRun(anyString(), any(), any())).thenAnswer(call -> {
            call.<Runnable>getArgument(2).run();
            return true;
        });
        when(providers.require("local")).thenReturn(storage);
        when(deletions.pending(20)).thenReturn(List.of(new PendingDeletion(1, "local", "failed.png", null),
                new PendingDeletion(2, "local", "ready.png", null),
                new PendingDeletion(3, MediaAsset.EXTERNAL_LINK_LOCATION, "https://old.example/file.png", null)));
        doThrow(new IllegalStateException("storage unavailable")).when(storage).deleteObject(new StorageObjectRef("failed.png", null));

        new MediaAssetDeletionWorker(deletions, providers, tasks).clean();

        verify(deletions).retry(1);
        verify(deletions, never()).complete(1);
        verify(storage).deleteObject(new StorageObjectRef("ready.png", null));
        verify(deletions).complete(2);
        verify(deletions).complete(3);
        verify(providers, never()).require(MediaAsset.EXTERNAL_LINK_LOCATION);
    }

    @Test
    void anotherInstancesLeasePreventsStorageWork() {
        var deletions = mock(MediaAssetDeletionPort.class);
        var providers = mock(ObjectStorageProviderRegistry.class);
        new MediaAssetDeletionWorker(deletions, providers, mock(ScheduledTaskRunner.class)).clean();
        verifyNoInteractions(deletions, providers);
    }
}
