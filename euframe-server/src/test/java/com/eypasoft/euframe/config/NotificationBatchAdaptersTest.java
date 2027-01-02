package com.eypasoft.euframe.config;

import com.eypasoft.euframe.engagement.interaction.application.port.out.CommentNotificationPort.CommentNotification;
import com.eypasoft.euframe.forum.application.port.out.ForumNotificationPort.ForumNotification;
import com.eypasoft.euframe.message.notification.application.NotificationService;
import com.eypasoft.euframe.message.notification.application.port.out.NotificationPersistencePort.NewNotification;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class NotificationBatchAdaptersTest {

    @Test
    @SuppressWarnings("unchecked")
    void commentNotificationAdapterBatchesViaSingleSideEffectAndRecordBatch() {
        NotificationService notifications = mock(NotificationService.class);
        AfterCommitSideEffects sideEffects = mock(AfterCommitSideEffects.class);
        doAnswer(invocation -> {
            Runnable work = invocation.getArgument(1);
            work.run();
            return null;
        }).when(sideEffects).run(anyString(), any(Runnable.class));

        CommentNotificationAdapter adapter = new CommentNotificationAdapter(notifications, sideEffects);
        adapter.publishAll(List.of());
        verifyNoInteractions(sideEffects, notifications);

        adapter.publishAll(List.of(
                new CommentNotification(10L, "ARTICLE_COMMENT_MENTION", 7L, 42L, Map.of("k", "v"), "k:10"),
                new CommentNotification(11L, "ARTICLE_COMMENT", 7L, 42L, Map.of("k", "v"), "k:11")
        ));

        verify(sideEffects, times(1)).run(anyString(), any(Runnable.class));
        ArgumentCaptor<List<NewNotification>> captor = ArgumentCaptor.forClass(List.class);
        verify(notifications, times(1)).recordBatch(captor.capture());
        verify(notifications, never()).record(
                org.mockito.ArgumentMatchers.anyLong(), any(), any(), any(), any(), any(), any());
        assertThat(captor.getValue())
                .extracting(NewNotification::userId, NewNotification::targetType, NewNotification::targetId)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(10L, "ARTICLE", "42"),
                        org.assertj.core.groups.Tuple.tuple(11L, "ARTICLE", "42")
                );
    }

    @Test
    @SuppressWarnings("unchecked")
    void forumNotificationAdapterBatchesViaSingleSideEffectAndRecordBatch() {
        NotificationService notifications = mock(NotificationService.class);
        AfterCommitSideEffects sideEffects = mock(AfterCommitSideEffects.class);
        doAnswer(invocation -> {
            Runnable work = invocation.getArgument(1);
            work.run();
            return null;
        }).when(sideEffects).run(anyString(), any(Runnable.class));

        ForumNotificationAdapter adapter = new ForumNotificationAdapter(notifications, sideEffects);
        adapter.publishAll(List.of());
        verifyNoInteractions(sideEffects, notifications);

        adapter.publishAll(List.of(
                new ForumNotification(20L, "FORUM_MENTION", 7L, 99L, Map.of("t", "1"), "f:20"),
                new ForumNotification(21L, "FORUM_MENTION", 7L, 99L, Map.of("t", "1"), "f:21")
        ));

        verify(sideEffects, times(1)).run(anyString(), any(Runnable.class));
        ArgumentCaptor<List<NewNotification>> captor = ArgumentCaptor.forClass(List.class);
        verify(notifications, times(1)).recordBatch(captor.capture());
        verify(notifications, never()).record(
                org.mockito.ArgumentMatchers.anyLong(), any(), any(), any(), any(), any(), any());
        assertThat(captor.getValue())
                .extracting(NewNotification::userId, NewNotification::targetType, NewNotification::targetId)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(20L, "TOPIC", "99"),
                        org.assertj.core.groups.Tuple.tuple(21L, "TOPIC", "99")
                );
    }
}
