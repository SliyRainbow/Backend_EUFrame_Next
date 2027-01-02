package com.eypasoft.euframe.message.notification.application;

import com.eypasoft.euframe.message.notification.application.port.out.NotificationEventPort;
import com.eypasoft.euframe.message.notification.application.port.out.NotificationEventPort.CreatedNotification;
import com.eypasoft.euframe.message.notification.application.port.out.NotificationPersistencePort;
import com.eypasoft.euframe.message.notification.application.port.out.NotificationPersistencePort.NewNotification;
import com.eypasoft.euframe.message.notification.application.port.out.NotificationPersistencePort.NotificationPreferenceUpdate;
import com.eypasoft.euframe.message.notification.application.port.out.NotificationPersistencePort.NotificationPreferences;
import com.eypasoft.euframe.message.notification.application.port.out.NotificationPersistencePort.NotificationRecord;
import com.eypasoft.euframe.message.notification.application.port.out.NotificationPersistencePort.UnreadCounts;
import com.eypasoft.euframe.message.notification.application.query.NotificationPreferenceView;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import com.eypasoft.euframe.user.api.UserBlockDirectory;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class NotificationServiceTest {
    private static final long USER_ID = 100L;
    private static final long ACTOR_ID = 200L;

    @Test
    void listPopulatesPerCategoryUnreadCountsAndSkipsActorLookupForSystemOnlyPages() {
        var persistence = mock(NotificationPersistencePort.class);
        var events = mock(NotificationEventPort.class);
        var accounts = mock(IdentityAccountDirectory.class);
        var service = new NotificationService(persistence, events, accounts);

        var row = new NotificationRecord(11L, USER_ID, "MODERATION_REPORT_RESOLVED", null, "REPORT", "7",
                Map.of("title", "Resolved"), false, Instant.parse("2026-01-01T00:00:00Z"));
        when(persistence.findBefore(USER_ID, null, 21, NotificationCategory.SYSTEM)).thenReturn(List.of(row));
        when(persistence.unreadCounts(USER_ID)).thenReturn(new UnreadCounts(5, 2, 3));

        var page = service.list(USER_ID, null, 20, NotificationCategory.SYSTEM);

        assertThat(page.list()).hasSize(1);
        assertThat(page.list().getFirst().actorId()).isNull();
        assertThat(page.list().getFirst().actorName()).isNull();
        assertThat(page.hasMore()).isFalse();
        assertThat(page.nextCursor()).isNull();
        assertThat(page.unreadCount()).isEqualTo(5);
        assertThat(page.systemUnreadCount()).isEqualTo(2);
        assertThat(page.interactionsUnreadCount()).isEqualTo(3);
        verifyNoInteractions(accounts);
    }

    @Test
    void listResolvesActorsAndComputesNextCursorForInteractionsCategory() {
        var persistence = mock(NotificationPersistencePort.class);
        var events = mock(NotificationEventPort.class);
        var accounts = mock(IdentityAccountDirectory.class);
        var service = new NotificationService(persistence, events, accounts);

        var first = new NotificationRecord(30L, USER_ID, "REPLY", ACTOR_ID, "TOPIC", "1", Map.of(), false, Instant.now());
        var second = new NotificationRecord(29L, USER_ID, "MENTION", ACTOR_ID, "TOPIC", "2", Map.of(), false, Instant.now());
        when(persistence.findBefore(USER_ID, 40L, 2, NotificationCategory.INTERACTIONS)).thenReturn(List.of(first, second));
        when(persistence.unreadCounts(USER_ID)).thenReturn(new UnreadCounts(4, 1, 3));
        when(accounts.findByIds(Set.of(ACTOR_ID))).thenReturn(Map.of(ACTOR_ID,
                new IdentityAccountView(ACTOR_ID, "alice", "Alice", "/a.png", "", "USER", 1, 0L, 1)));

        var page = service.list(USER_ID, 40L, 1, NotificationCategory.INTERACTIONS);

        assertThat(page.list()).hasSize(1);
        assertThat(page.list().getFirst().id()).isEqualTo("30");
        assertThat(page.list().getFirst().actorName()).isEqualTo("Alice");
        assertThat(page.hasMore()).isTrue();
        assertThat(page.nextCursor()).isEqualTo("30");
        assertThat(page.unreadCount()).isEqualTo(4);
        assertThat(page.systemUnreadCount()).isEqualTo(1);
        assertThat(page.interactionsUnreadCount()).isEqualTo(3);
    }

    @Test
    void unreadCountsAndMarkAllReadDelegateWithDefaultAllCategory() {
        var persistence = mock(NotificationPersistencePort.class);
        var events = mock(NotificationEventPort.class);
        var accounts = mock(IdentityAccountDirectory.class);
        var service = new NotificationService(persistence, events, accounts);

        when(persistence.unreadCounts(USER_ID)).thenReturn(new UnreadCounts(6, 2, 4));
        when(persistence.markAllRead(USER_ID, NotificationCategory.ALL)).thenReturn(6);
        when(persistence.markAllRead(USER_ID, NotificationCategory.SYSTEM)).thenReturn(2);

        var counts = service.unreadCounts(USER_ID);
        assertThat(counts.total()).isEqualTo(6);
        assertThat(counts.systemUnreadCount()).isEqualTo(2);
        assertThat(counts.interactionsUnreadCount()).isEqualTo(4);

        assertThat(service.markAllRead(USER_ID)).isEqualTo(6);
        assertThat(service.markAllRead(USER_ID, null)).isEqualTo(6);
        assertThat(service.markAllRead(USER_ID, NotificationCategory.SYSTEM)).isEqualTo(2);

        verify(persistence).markAllRead(USER_ID, NotificationCategory.SYSTEM);
    }

    @Test
    void recordSuppressesMentionCommentAndForumNotificationsWhenRecipientBlockedActor() {
        var persistence = mock(NotificationPersistencePort.class);
        var events = mock(NotificationEventPort.class);
        var accounts = mock(IdentityAccountDirectory.class);
        var userBlocks = mock(UserBlockDirectory.class);
        var service = new NotificationService(persistence, events, accounts, userBlocks);

        when(userBlocks.isBlocked(USER_ID, ACTOR_ID)).thenReturn(true);

        for (String type : List.of(
                "ARTICLE_COMMENT",
                "ARTICLE_COMMENT_REPLY",
                "ARTICLE_COMMENT_MENTION",
                "ARTICLE_LIKE",
                "ARTICLE_COMMENT_LIKE",
                "FORUM_REPLY",
                "FORUM_REPLY_CHILD",
                "FORUM_MENTION",
                "FORUM_REPLY_LIKE"
        )) {
            service.record(USER_ID, type, ACTOR_ID, "ARTICLE", "1", Map.of("excerpt", "hi"), null);
        }

        verify(persistence, never()).insertIfAbsent(any(NewNotification.class));
        verifyNoInteractions(events);
    }

    @Test
    void recordDeliversNotificationsForNonBlockedActorsStaffAndSystemEvents() {
        var persistence = mock(NotificationPersistencePort.class);
        var events = mock(NotificationEventPort.class);
        var accounts = mock(IdentityAccountDirectory.class);
        var userBlocks = mock(UserBlockDirectory.class);
        var service = new NotificationService(persistence, events, accounts, userBlocks);

        when(userBlocks.isBlocked(USER_ID, ACTOR_ID)).thenReturn(false);
        var row = new NotificationRecord(50L, USER_ID, "ARTICLE_COMMENT_MENTION", ACTOR_ID, "ARTICLE", "1",
                Map.of(), false, Instant.now());
        when(persistence.insertIfAbsent(any(NewNotification.class))).thenReturn(Optional.of(row));
        when(accounts.findByIds(Set.of(ACTOR_ID))).thenReturn(Map.of(ACTOR_ID,
                new IdentityAccountView(ACTOR_ID, "staff", "Staff", "/s.png", "", "ADMIN", 1, 0L, 1)));

        service.record(USER_ID, "ARTICLE_COMMENT_MENTION", ACTOR_ID, "ARTICLE", "1", Map.of());
        // System/moderation notification is never suppressed even if actorId is non-null or null
        service.record(USER_ID, "MODERATION_REPORT_RESOLVED", null, "REPORT", "9", Map.of());

        verify(persistence, times(2)).insertIfAbsent(any(NewNotification.class));
    }

    @Test
    void unreadCountsAndListPropagateInteractionSubCategoryCounts() {
        var persistence = mock(NotificationPersistencePort.class);
        var events = mock(NotificationEventPort.class);
        var accounts = mock(IdentityAccountDirectory.class);
        var service = new NotificationService(persistence, events, accounts);

        when(persistence.findBefore(USER_ID, null, 21, NotificationCategory.REPLIES)).thenReturn(List.of());
        when(persistence.unreadCounts(USER_ID)).thenReturn(new UnreadCounts(10, 2, 8, 4, 2, 1));

        var page = service.list(USER_ID, null, 20, NotificationCategory.REPLIES);
        assertThat(page.unreadCount()).isEqualTo(10);
        assertThat(page.systemUnreadCount()).isEqualTo(2);
        assertThat(page.interactionsUnreadCount()).isEqualTo(8);
        assertThat(page.repliesUnreadCount()).isEqualTo(4);
        assertThat(page.mentionsUnreadCount()).isEqualTo(2);
        assertThat(page.likesUnreadCount()).isEqualTo(1);

        var counts = service.unreadCounts(USER_ID);
        assertThat(counts.total()).isEqualTo(10);
        assertThat(counts.systemUnreadCount()).isEqualTo(2);
        assertThat(counts.interactionsUnreadCount()).isEqualTo(8);
        assertThat(counts.repliesUnreadCount()).isEqualTo(4);
        assertThat(counts.mentionsUnreadCount()).isEqualTo(2);
        assertThat(counts.likesUnreadCount()).isEqualTo(1);
    }

    @Test
    void getAndUpdatePreferencesDelegateToPersistence() {
        var persistence = mock(NotificationPersistencePort.class);
        var events = mock(NotificationEventPort.class);
        var accounts = mock(IdentityAccountDirectory.class);
        var service = new NotificationService(persistence, events, accounts);

        when(persistence.findPreferences(USER_ID)).thenReturn(new NotificationPreferences(true, false, true, false));
        when(persistence.savePreferences(USER_ID, new NotificationPreferenceUpdate(false, true, true, false)))
                .thenReturn(new NotificationPreferences(false, true, true, false));

        assertThat(service.getPreferences(USER_ID))
                .isEqualTo(new NotificationPreferenceView(true, false, true, false));
        assertThat(service.updatePreferences(USER_ID, false, true, true, false))
                .isEqualTo(new NotificationPreferenceView(false, true, true, false));
    }

    @Test
    void recordSuppressesMutedCategoriesAndNonCriticalSystemAlertsBeforePersistenceAndOutbox() {
        var persistence = mock(NotificationPersistencePort.class);
        var events = mock(NotificationEventPort.class);
        var accounts = mock(IdentityAccountDirectory.class);
        var service = new NotificationService(persistence, events, accounts);

        when(persistence.findPreferences(USER_ID)).thenReturn(new NotificationPreferences(true, true, true, true));

        for (String replyType : List.of("FORUM_REPLY", "FORUM_REPLY_CHILD", "ARTICLE_COMMENT", "ARTICLE_COMMENT_REPLY")) {
            service.record(USER_ID, replyType, ACTOR_ID, "TOPIC", "1", Map.of());
        }
        for (String mentionType : List.of("FORUM_MENTION", "ARTICLE_COMMENT_MENTION")) {
            service.record(USER_ID, mentionType, ACTOR_ID, "TOPIC", "2", Map.of());
        }
        for (String likeType : List.of("FORUM_REPLY_LIKE", "ARTICLE_LIKE", "ARTICLE_COMMENT_LIKE")) {
            service.record(USER_ID, likeType, ACTOR_ID, "ARTICLE", "3", Map.of());
        }
        service.record(USER_ID, "SYSTEM_ANNOUNCEMENT", null, "SYSTEM", "4", Map.of());
        service.record(USER_ID, "FORUM_TOPIC_FEATURED", null, "TOPIC", "5", Map.of());

        verify(persistence, never()).insertIfAbsent(any(NewNotification.class));
        verifyNoInteractions(events);
    }

    @Test
    void recordNeverSuppressesCriticalModerationSanctionOrCommerceAlertsEvenWhenAllMuted() {
        var persistence = mock(NotificationPersistencePort.class);
        var events = mock(NotificationEventPort.class);
        var accounts = mock(IdentityAccountDirectory.class);
        var service = new NotificationService(persistence, events, accounts);

        when(persistence.findPreferences(USER_ID)).thenReturn(new NotificationPreferences(true, true, true, true));
        when(persistence.insertIfAbsent(any(NewNotification.class))).thenAnswer(inv -> {
            NewNotification n = inv.getArgument(0);
            return Optional.of(new NotificationRecord(1L, n.userId(), n.type(), n.actorId(),
                    n.targetType(), n.targetId(), n.payload(), false, Instant.now()));
        });

        List<String> criticalTypes = List.of(
                "MODERATION_REPORT_RESOLVED",
                "MODERATION_SANCTION_MUTED",
                "MODERATION_APPEAL_APPROVED",
                "ORDER_SHIPPED",
                "ORDER_REFUNDED",
                "AFTER_SALE_APPROVED",
                "MERCHANT_ORDER_PAID",
                "MERCHANT_WITHDRAWAL_PAID",
                "COMMENT_DELETED",
                "CONTENT_TAKEN_DOWN",
                "CONTENT_DELETED",
                "CONTENT_REJECTED",
                "FORUM_TOPIC_REJECTED"
        );
        for (String type : criticalTypes) {
            service.record(USER_ID, type, null, "SYSTEM", "1", Map.of());
        }

        verify(persistence, times(criticalTypes.size())).insertIfAbsent(any(NewNotification.class));
        verify(persistence, never()).findPreferences(USER_ID);
    }

    @Test
    void recordBatchExecutesSingleBlockPreferenceInsertAndActorQueriesWhilePreservingSuppressionAndDedupe() {
        var persistence = mock(NotificationPersistencePort.class);
        var events = mock(NotificationEventPort.class);
        var accounts = mock(IdentityAccountDirectory.class);
        var userBlocks = mock(UserBlockDirectory.class);
        var service = new NotificationService(persistence, events, accounts, userBlocks);

        long blockedRecipient = 101L;
        long mutedRecipient = 102L;
        long dedupedRecipient = 103L;
        long deliveredA = 104L;
        long deliveredB = 105L;

        List<NewNotification> batch = List.of(
                new NewNotification(blockedRecipient, "FORUM_MENTION", ACTOR_ID, "TOPIC", "42", Map.of(), "k:101"),
                new NewNotification(mutedRecipient, "FORUM_MENTION", ACTOR_ID, "TOPIC", "42", Map.of(), "k:102"),
                new NewNotification(dedupedRecipient, "FORUM_MENTION", ACTOR_ID, "TOPIC", "42", Map.of(), "k:103"),
                new NewNotification(deliveredA, "FORUM_MENTION", ACTOR_ID, "TOPIC", "42", Map.of(), "k:104"),
                new NewNotification(deliveredB, "FORUM_MENTION", ACTOR_ID, "TOPIC", "42", Map.of(), "k:105")
        );

        when(userBlocks.blockerIdsOf(
                Set.of(blockedRecipient, mutedRecipient, dedupedRecipient, deliveredA, deliveredB), ACTOR_ID))
                .thenReturn(Set.of(blockedRecipient));
        when(persistence.findPreferencesByUserIds(Set.of(mutedRecipient, dedupedRecipient, deliveredA, deliveredB)))
                .thenReturn(Map.of(
                        mutedRecipient, new NotificationPreferences(false, true, false, false),
                        deliveredA, NotificationPreferences.DEFAULT
                ));
        when(persistence.insertAllIfAbsent(List.of(batch.get(2), batch.get(3), batch.get(4))))
                .thenReturn(List.of(
                        new NotificationRecord(10L, deliveredA, "FORUM_MENTION", ACTOR_ID, "TOPIC", "42",
                                Map.of(), false, Instant.now()),
                        new NotificationRecord(11L, deliveredB, "FORUM_MENTION", ACTOR_ID, "TOPIC", "42",
                                Map.of(), false, Instant.now())
                ));
        when(accounts.findByIds(Set.of(ACTOR_ID))).thenReturn(Map.of(
                ACTOR_ID, new IdentityAccountView(ACTOR_ID, "alice", "Alice", "/a.png", "", "USER", 1, 0L, 1)));

        service.recordBatch(batch);

        verify(userBlocks, times(1)).blockerIdsOf(anyCollection(), eq(ACTOR_ID));
        verify(userBlocks, never()).isBlocked(anyLong(), anyLong());
        verify(persistence, times(1)).findPreferencesByUserIds(anyCollection());
        verify(persistence, never()).findPreferences(anyLong());
        verify(persistence, times(1)).insertAllIfAbsent(anyList());
        verify(persistence, never()).insertIfAbsent(any());
        verify(accounts, times(1)).findByIds(Set.of(ACTOR_ID));
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<CreatedNotification>> outboxCaptor = ArgumentCaptor.forClass(List.class);
        verify(events, times(1)).enqueueCreatedBatch(outboxCaptor.capture());
        verify(events, never()).enqueueCreated(anyLong(), any());
        assertThat(outboxCaptor.getValue())
                .extracting(CreatedNotification::userId, item -> item.notification().id(), item -> item.notification().actorName())
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(deliveredA, "10", "Alice"),
                        org.assertj.core.groups.Tuple.tuple(deliveredB, "11", "Alice")
                );
    }
}
