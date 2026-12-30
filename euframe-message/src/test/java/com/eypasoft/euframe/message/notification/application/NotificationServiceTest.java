package com.eypasoft.euframe.message.notification.application;

import com.eypasoft.euframe.message.notification.application.port.out.NotificationEventPort;
import com.eypasoft.euframe.message.notification.application.port.out.NotificationPersistencePort;
import com.eypasoft.euframe.message.notification.application.port.out.NotificationPersistencePort.NotificationRecord;
import com.eypasoft.euframe.message.notification.application.port.out.NotificationPersistencePort.UnreadCounts;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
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
}
