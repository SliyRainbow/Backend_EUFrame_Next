package com.eypasoft.euframe.config;

import com.eypasoft.euframe.message.notification.application.NotificationService;
import com.eypasoft.euframe.message.notification.application.port.out.NotificationPersistencePort.NewNotification;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class NotificationDispatchSupportTest {

    @Test
    void publishOneShortCircuitsNullAndDispatchesMappedRecord() {
        NotificationService notifications = mock(NotificationService.class);
        AfterCommitSideEffects sideEffects = mock(AfterCommitSideEffects.class);
        doAnswer(invocation -> {
            Runnable work = invocation.getArgument(1);
            work.run();
            return null;
        }).when(sideEffects).run(anyString(), any(Runnable.class));

        NotificationDispatchSupport.publishOne(
                notifications, sideEffects, "test-notification", null, NotificationDispatchSupportTest::toNotification);
        verifyNoInteractions(sideEffects, notifications);

        NotificationDispatchSupport.publishOne(
                notifications, sideEffects, "test-notification", 42L, NotificationDispatchSupportTest::toNotification);

        verify(sideEffects, times(1)).run(eq("test-notification"), any(Runnable.class));
        verify(notifications, times(1)).record(
                42L, "TEST_EVENT", 7L, "ITEM", "42", Map.of("id", "42"), "test:42");
    }

    @Test
    void publishBatchShortCircuitsNullEmptyAndAllNullInputs() {
        NotificationService notifications = mock(NotificationService.class);
        AfterCommitSideEffects sideEffects = mock(AfterCommitSideEffects.class);

        NotificationDispatchSupport.publishBatch(
                notifications, sideEffects, "test-batch", null, NotificationDispatchSupportTest::toNotification);
        NotificationDispatchSupport.publishBatch(
                notifications, sideEffects, "test-batch", List.of(), NotificationDispatchSupportTest::toNotification);
        NotificationDispatchSupport.publishBatch(
                notifications,
                sideEffects,
                "test-batch",
                Arrays.asList((Long) null, null),
                NotificationDispatchSupportTest::toNotification);

        verifyNoInteractions(sideEffects, notifications);
    }

    @Test
    @SuppressWarnings("unchecked")
    void publishBatchDefensivelyCopiesAndFiltersNullElementsBeforeDeferredExecution() {
        NotificationService notifications = mock(NotificationService.class);
        AfterCommitSideEffects sideEffects = mock(AfterCommitSideEffects.class);
        List<Runnable> scheduled = new ArrayList<>();
        doAnswer(invocation -> {
            scheduled.add(invocation.getArgument(1));
            return null;
        }).when(sideEffects).run(anyString(), any(Runnable.class));

        List<Long> mutableInput = new ArrayList<>(Arrays.asList(10L, null, 20L));
        NotificationDispatchSupport.publishBatch(
                notifications, sideEffects, "test-batch", mutableInput, NotificationDispatchSupportTest::toNotification);

        // Mutating caller list after scheduling must not affect deferred after-commit dispatch.
        mutableInput.clear();
        mutableInput.add(99L);

        verify(sideEffects, times(1)).run(eq("test-batch"), any(Runnable.class));
        assertThat(scheduled).hasSize(1);
        scheduled.getFirst().run();

        ArgumentCaptor<List<NewNotification>> captor = ArgumentCaptor.forClass(List.class);
        verify(notifications, times(1)).recordBatch(captor.capture());
        assertThat(captor.getValue()).containsExactly(
                toNotification(10L),
                toNotification(20L));
    }

    private static NewNotification toNotification(Long id) {
        return new NewNotification(id, "TEST_EVENT", 7L, "ITEM", String.valueOf(id), Map.of("id", String.valueOf(id)), "test:" + id);
    }
}
