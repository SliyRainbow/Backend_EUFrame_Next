package com.eypasoft.euframe.content.application.command;

import com.eypasoft.euframe.common.service.ScheduledTaskRunner;
import com.eypasoft.euframe.content.application.port.out.MediaObjectRegistrationQuery;
import com.eypasoft.euframe.objectstorage.ObjectStorageProvider;
import com.eypasoft.euframe.objectstorage.ObjectStorageProviderRegistry;
import com.eypasoft.euframe.objectstorage.ProviderDescriptor;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MediaUploadOrphanReconcilerTest {

    private final MediaObjectRegistrationQuery registrations = mock(MediaObjectRegistrationQuery.class);
    private final ObjectStorageProviderRegistry providers = mock(ObjectStorageProviderRegistry.class);
    private final ScheduledTaskRunner taskLock = mock(ScheduledTaskRunner.class);
    private final MediaUploadOrphanReconciler reconciler =
            new MediaUploadOrphanReconciler(providers, taskLock, registrations);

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
    void checksRegistrationAndAbandonmentBeforeRecoveringProviderJournals() {
        runDirectlyUnderTheLease();
        ObjectStorageProvider provider = provider("local");
        when(providers.require("local")).thenReturn(provider);
        when(providers.recoveryLocationCodes()).thenReturn(List.of("local"));
        when(registrations.isRegistered("local", "registered-object")).thenReturn(true);
        when(registrations.isUploadAbandoned("local", "abandoned-upload")).thenReturn(true);
        doAnswer(call -> {
            Predicate<String> registered = call.getArgument(0);
            Predicate<String> abandoned = call.getArgument(1);
            assertTrue(registered.test("registered-object"));
            assertFalse(registered.test("unknown-object"));
            assertTrue(abandoned.test("abandoned-upload"));
            assertFalse(abandoned.test("active-upload"));
            return null;
        }).when(provider).recoverOrphanedUploads(any(), any());

        reconciler.reconcile();

        verify(provider).recoverOrphanedUploads(any(), any());
        verify(provider, never()).abortUpload(any());
    }

    @Test
    void providerLocalOrphanRecoveryRunsForEveryProviderAndToleratesFailures() {
        runDirectlyUnderTheLease();
        ObjectStorageProvider healthy = provider("fixture-vendor");
        ObjectStorageProvider broken = provider("s3");
        doThrow(new IllegalStateException("boom")).when(broken).recoverOrphanedUploads(any(), any());
        when(providers.recoveryLocationCodes()).thenReturn(List.of("disabled-broken", "s3", "fixture-vendor"));
        when(providers.require("disabled-broken")).thenThrow(new IllegalStateException("construction failed"));
        when(providers.require("s3")).thenReturn(broken);
        when(providers.require("fixture-vendor")).thenReturn(healthy);

        reconciler.reconcile();

        verify(broken).recoverOrphanedUploads(any(), any());
        verify(healthy).recoverOrphanedUploads(any(), any());
    }
}
