package com.eypasoft.euframe.message.notification;

import com.eypasoft.euframe.message.notification.adapter.out.persistence.JdbcNotificationPersistenceAdapter;
import com.eypasoft.euframe.message.notification.adapter.out.realtime.NotificationOutboxAdapter;
import com.eypasoft.euframe.message.notification.application.NotificationCategory;
import com.eypasoft.euframe.message.notification.application.NotificationService;
import com.eypasoft.euframe.message.notification.application.port.out.NotificationEventPort;
import com.eypasoft.euframe.message.realtime.RealtimeOutboxService;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NotificationPersistenceIntegrationTest {
    private static final long RECIPIENT = 9860810;
    private static final long OTHER = 9860811;
    private static final long ACTOR = 9860812;
    private JdbcTemplate jdbc;
    private JdbcNotificationPersistenceAdapter persistence;
    private DataSourceTransactionManager manager;
    private NotificationService service;
    private NotificationEventPort events;
    private IdentityAccountDirectory accounts;
    private ObjectMapper mapper;

    @BeforeEach void setUp() {
        var source = PostgresIntegrationDatabase.dataSource();
        jdbc = new JdbcTemplate(source);
        var namedJdbc = new NamedParameterJdbcTemplate(source);
        manager = new DataSourceTransactionManager(source);
        mapper = JsonMapper.builder().build();
        persistence = new JdbcNotificationPersistenceAdapter(namedJdbc, mapper);
        events = new NotificationOutboxAdapter(new RealtimeOutboxService(namedJdbc, mapper));
        accounts = mock(IdentityAccountDirectory.class);
        when(accounts.findByIds(anyCollection())).thenReturn(Map.of(ACTOR,
                new IdentityAccountView(ACTOR, "actor", "Actor", "", "", "USER", 1, 0L, 1)));
        service = proxied(events);
        for (long id : new long[]{RECIPIENT, OTHER, ACTOR}) {
            jdbc.update("""
                    INSERT INTO identity.user_account(id,username,password,role,status,created_at,updated_at,version,token_version)
                    VALUES(?,?,'x','USER',1,now(),now(),0,0)
                    """, id, "notification-test-" + id);
        }
    }

    @AfterEach void cleanUp() {
        jdbc.update("DELETE FROM message.outbox_event WHERE aggregate_type='NOTIFICATION' AND payload->>'userId' IN (?,?)",
                Long.toString(RECIPIENT), Long.toString(OTHER));
        jdbc.update("DELETE FROM message.notification WHERE user_id IN (?,?)", RECIPIENT, OTHER);
        jdbc.update("DELETE FROM message.notification_preference WHERE user_id IN (?,?)", RECIPIENT, OTHER);
        jdbc.update("DELETE FROM identity.user_account WHERE id IN (?,?,?)", RECIPIENT, OTHER, ACTOR);
    }

    @Test void concurrentDuplicateRecordsCreateExactlyOneNotificationAndOneDeliveryWork() throws Exception {
        String key = "notification-test:" + UUID.randomUUID();
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> record(service, RECIPIENT, key));
            var second = pool.submit(() -> record(service, RECIPIENT, key));
            first.get(10, TimeUnit.SECONDS);
            second.get(10, TimeUnit.SECONDS);
        }
        assertThat(notificationCount()).isEqualTo(1);
        assertThat(outboxCount()).isEqualTo(1);
        var row = service.list(RECIPIENT, null, 20).list().getFirst();
        var payload = mapper.readTree(jdbc.queryForObject("""
                SELECT payload::text FROM message.outbox_event
                WHERE aggregate_type='NOTIFICATION' AND payload->>'userId'=?
                """, String.class, Long.toString(RECIPIENT)));
        assertThat(payload.path("notification").path("id").isTextual()).isTrue();
        assertThat(payload.path("notification").path("id").asText()).isEqualTo(row.id());
        assertThat(payload.path("notification").path("actorId").asText()).isEqualTo(Long.toString(ACTOR));
    }

    @Test void deliveryEnqueueFailureRollsBackBothTheNotificationAndTheOutboxInsert() {
        var failing = proxied((userId, view) -> {
            events.enqueueCreated(userId, view);
            throw new IllegalStateException("failure after outbox insert");
        });
        assertThatThrownBy(() -> record(failing, RECIPIENT, "rollback:" + UUID.randomUUID()))
                .isInstanceOf(IllegalStateException.class);
        assertThat(notificationCount()).isZero();
        assertThat(outboxCount()).isZero();
    }

    @Test void theIndependentNotificationTransactionSurvivesAnOuterRollback() {
        var transaction = new TransactionTemplate(manager);
        transaction.executeWithoutResult(status -> {
            record(service, RECIPIENT, "independent:" + UUID.randomUUID());
            status.setRollbackOnly();
        });
        assertThat(notificationCount()).isEqualTo(1);
        assertThat(outboxCount()).isEqualTo(1);
    }

    @Test void keysetPaginationIsBoundedAndActorLookupIsBatchedPerPage() {
        for (int i = 0; i < 3; i++) record(service, RECIPIENT, "page:" + i + ":" + UUID.randomUUID());
        record(service, OTHER, "other:" + UUID.randomUUID());
        clearInvocations(accounts);
        var first = service.list(RECIPIENT, null, 2);
        assertThat(first.list()).hasSize(2).allMatch(item -> "Actor".equals(item.actorName()));
        assertThat(first.hasMore()).isTrue();
        assertThat(first.nextCursor()).isEqualTo(first.list().getLast().id());
        assertThat(first.unreadCount()).isEqualTo(3);
        verify(accounts, times(1)).findByIds(java.util.Set.of(ACTOR));
        var second = service.list(RECIPIENT, Long.valueOf(first.nextCursor()), 2);
        assertThat(second.list()).hasSize(1);
        assertThat(second.hasMore()).isFalse();
        assertThat(second.nextCursor()).isNull();
        assertThat(second.list()).noneMatch(first.list()::contains);
        assertThatThrownBy(() -> persistence.findBefore(RECIPIENT, null, 1000))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void readMutationsAreRecipientScopedAndIdempotent() {
        record(service, RECIPIENT, "read:" + UUID.randomUUID());
        long id = Long.parseLong(service.list(RECIPIENT, null, 20).list().getFirst().id());
        assertThat(service.markRead(OTHER, id)).isZero();
        assertThat(service.unreadCount(RECIPIENT)).isEqualTo(1);
        assertThat(service.markRead(RECIPIENT, id)).isEqualTo(1);
        assertThat(service.markRead(RECIPIENT, id)).isZero();
        record(service, OTHER, "other-read:" + UUID.randomUUID());
        assertThat(service.markAllRead(RECIPIENT)).isZero();
        assertThat(service.unreadCount(OTHER)).isEqualTo(1);
    }

    @Test void categoryListingSeparatesSystemAndInteractionNotificationsWithAccurateUnreadCounts() {
        recordSystem(service, RECIPIENT, "sys-1:" + UUID.randomUUID());
        record(service, RECIPIENT, "int-1:" + UUID.randomUUID());
        recordSystem(service, RECIPIENT, "sys-2:" + UUID.randomUUID());
        record(service, RECIPIENT, "int-2:" + UUID.randomUUID());
        record(service, RECIPIENT, "int-3:" + UUID.randomUUID());
        recordSystem(service, OTHER, "other-sys:" + UUID.randomUUID());

        var allPage = service.list(RECIPIENT, null, 20, NotificationCategory.ALL);
        assertThat(allPage.list()).hasSize(5);
        assertThat(allPage.unreadCount()).isEqualTo(5);
        assertThat(allPage.systemUnreadCount()).isEqualTo(2);
        assertThat(allPage.interactionsUnreadCount()).isEqualTo(3);

        var systemFirst = service.list(RECIPIENT, null, 1, NotificationCategory.SYSTEM);
        assertThat(systemFirst.list()).hasSize(1).allMatch(item -> item.actorId() == null);
        assertThat(systemFirst.hasMore()).isTrue();
        assertThat(systemFirst.unreadCount()).isEqualTo(5);
        assertThat(systemFirst.systemUnreadCount()).isEqualTo(2);
        assertThat(systemFirst.interactionsUnreadCount()).isEqualTo(3);

        var systemSecond = service.list(RECIPIENT, Long.valueOf(systemFirst.nextCursor()), 1, NotificationCategory.SYSTEM);
        assertThat(systemSecond.list()).hasSize(1).allMatch(item -> item.actorId() == null);
        assertThat(systemSecond.hasMore()).isFalse();
        assertThat(systemSecond.nextCursor()).isNull();
        assertThat(systemSecond.list().getFirst().id()).isNotEqualTo(systemFirst.list().getFirst().id());

        var interactionsPage = service.list(RECIPIENT, null, 20, NotificationCategory.INTERACTIONS);
        assertThat(interactionsPage.list()).hasSize(3).allMatch(item -> Long.toString(ACTOR).equals(item.actorId()));
        assertThat(interactionsPage.unreadCount()).isEqualTo(5);
        assertThat(interactionsPage.systemUnreadCount()).isEqualTo(2);
        assertThat(interactionsPage.interactionsUnreadCount()).isEqualTo(3);

        var counts = service.unreadCounts(RECIPIENT);
        assertThat(counts.total()).isEqualTo(5);
        assertThat(counts.systemUnreadCount()).isEqualTo(2);
        assertThat(counts.interactionsUnreadCount()).isEqualTo(3);
    }

    @Test void markAllReadScopedByCategoryLeavesOtherCategoryUnread() {
        recordSystem(service, RECIPIENT, "scope-sys-1:" + UUID.randomUUID());
        recordSystem(service, RECIPIENT, "scope-sys-2:" + UUID.randomUUID());
        record(service, RECIPIENT, "scope-int-1:" + UUID.randomUUID());
        record(service, RECIPIENT, "scope-int-2:" + UUID.randomUUID());
        recordSystem(service, OTHER, "scope-other-sys:" + UUID.randomUUID());

        assertThat(service.markAllRead(RECIPIENT, NotificationCategory.SYSTEM)).isEqualTo(2);
        var afterSystemRead = service.unreadCounts(RECIPIENT);
        assertThat(afterSystemRead.total()).isEqualTo(2);
        assertThat(afterSystemRead.systemUnreadCount()).isZero();
        assertThat(afterSystemRead.interactionsUnreadCount()).isEqualTo(2);
        assertThat(service.unreadCounts(OTHER).systemUnreadCount()).isEqualTo(1);

        assertThat(service.markAllRead(RECIPIENT, NotificationCategory.INTERACTIONS)).isEqualTo(2);
        var afterInteractionsRead = service.unreadCounts(RECIPIENT);
        assertThat(afterInteractionsRead.total()).isZero();
        assertThat(afterInteractionsRead.systemUnreadCount()).isZero();
        assertThat(afterInteractionsRead.interactionsUnreadCount()).isZero();

        recordSystem(service, RECIPIENT, "scope-all-sys:" + UUID.randomUUID());
        record(service, RECIPIENT, "scope-all-int:" + UUID.randomUUID());
        assertThat(service.markAllRead(RECIPIENT, NotificationCategory.ALL)).isEqualTo(2);
        assertThat(service.unreadCounts(RECIPIENT).total()).isZero();
    }

    @Test void interactionSubCategoriesSupportKeysetPaginationSplitUnreadCountsAndScopedMarkAllRead() {
        recordType(service, RECIPIENT, "FORUM_REPLY", ACTOR, "sub-r1:" + UUID.randomUUID());
        recordType(service, RECIPIENT, "ARTICLE_COMMENT_REPLY", ACTOR, "sub-r2:" + UUID.randomUUID());
        recordType(service, RECIPIENT, "FORUM_MENTION", ACTOR, "sub-m1:" + UUID.randomUUID());
        recordType(service, RECIPIENT, "ARTICLE_COMMENT_MENTION", ACTOR, "sub-m2:" + UUID.randomUUID());
        recordType(service, RECIPIENT, "FORUM_REPLY_LIKE", ACTOR, "sub-l1:" + UUID.randomUUID());
        recordType(service, RECIPIENT, "ARTICLE_LIKE", ACTOR, "sub-l2:" + UUID.randomUUID());
        recordType(service, RECIPIENT, "ARTICLE_COMMENT_LIKE", ACTOR, "sub-l3:" + UUID.randomUUID());
        recordSystem(service, RECIPIENT, "sub-s1:" + UUID.randomUUID());

        var counts = service.unreadCounts(RECIPIENT);
        assertThat(counts.total()).isEqualTo(8);
        assertThat(counts.systemUnreadCount()).isEqualTo(1);
        assertThat(counts.interactionsUnreadCount()).isEqualTo(7);
        assertThat(counts.repliesUnreadCount()).isEqualTo(2);
        assertThat(counts.mentionsUnreadCount()).isEqualTo(2);
        assertThat(counts.likesUnreadCount()).isEqualTo(3);

        var repliesFirst = service.list(RECIPIENT, null, 1, NotificationCategory.REPLIES);
        assertThat(repliesFirst.list()).hasSize(1);
        assertThat(repliesFirst.list().getFirst().type()).isEqualTo("ARTICLE_COMMENT_REPLY");
        assertThat(repliesFirst.hasMore()).isTrue();
        assertThat(repliesFirst.nextCursor()).isEqualTo(repliesFirst.list().getFirst().id());
        assertThat(repliesFirst.repliesUnreadCount()).isEqualTo(2);
        assertThat(repliesFirst.mentionsUnreadCount()).isEqualTo(2);
        assertThat(repliesFirst.likesUnreadCount()).isEqualTo(3);

        var repliesSecond = service.list(RECIPIENT, Long.valueOf(repliesFirst.nextCursor()), 1, NotificationCategory.REPLIES);
        assertThat(repliesSecond.list()).hasSize(1);
        assertThat(repliesSecond.list().getFirst().type()).isEqualTo("FORUM_REPLY");
        assertThat(repliesSecond.hasMore()).isFalse();
        assertThat(repliesSecond.nextCursor()).isNull();

        var mentionsPage = service.list(RECIPIENT, null, 20, NotificationCategory.MENTIONS);
        assertThat(mentionsPage.list()).hasSize(2)
                .extracting(item -> item.type())
                .containsExactly("ARTICLE_COMMENT_MENTION", "FORUM_MENTION");

        var likesPage = service.list(RECIPIENT, null, 20, NotificationCategory.LIKES);
        assertThat(likesPage.list()).hasSize(3)
                .extracting(item -> item.type())
                .containsExactly("ARTICLE_COMMENT_LIKE", "ARTICLE_LIKE", "FORUM_REPLY_LIKE");

        assertThat(service.markAllRead(RECIPIENT, NotificationCategory.LIKES)).isEqualTo(3);
        var afterLikesRead = service.unreadCounts(RECIPIENT);
        assertThat(afterLikesRead.total()).isEqualTo(5);
        assertThat(afterLikesRead.systemUnreadCount()).isEqualTo(1);
        assertThat(afterLikesRead.interactionsUnreadCount()).isEqualTo(4);
        assertThat(afterLikesRead.repliesUnreadCount()).isEqualTo(2);
        assertThat(afterLikesRead.mentionsUnreadCount()).isEqualTo(2);
        assertThat(afterLikesRead.likesUnreadCount()).isZero();

        assertThat(service.markAllRead(RECIPIENT, NotificationCategory.MENTIONS)).isEqualTo(2);
        assertThat(service.unreadCounts(RECIPIENT).mentionsUnreadCount()).isZero();
        assertThat(service.unreadCounts(RECIPIENT).repliesUnreadCount()).isEqualTo(2);

        assertThat(service.markAllRead(RECIPIENT, NotificationCategory.REPLIES)).isEqualTo(2);
        assertThat(service.unreadCounts(RECIPIENT).repliesUnreadCount()).isZero();
        assertThat(service.unreadCounts(RECIPIENT).systemUnreadCount()).isEqualTo(1);
    }

    @Test void mutePreferencesPersistSuppressMutedNotificationsAndNeverBlockCriticalAlerts() {
        var initial = service.getPreferences(RECIPIENT);
        assertThat(initial.muteReplies()).isFalse();
        assertThat(initial.muteMentions()).isFalse();
        assertThat(initial.muteLikes()).isFalse();
        assertThat(initial.muteSystem()).isFalse();

        var updated = service.updatePreferences(RECIPIENT, false, false, true, true);
        assertThat(updated.muteReplies()).isFalse();
        assertThat(updated.muteMentions()).isFalse();
        assertThat(updated.muteLikes()).isTrue();
        assertThat(updated.muteSystem()).isTrue();

        var reloaded = service.getPreferences(RECIPIENT);
        assertThat(reloaded).isEqualTo(updated);

        // Partial update preserves existing flags when fields are null.
        var partial = service.updatePreferences(RECIPIENT, true, null, null, null);
        assertThat(partial.muteReplies()).isTrue();
        assertThat(partial.muteMentions()).isFalse();
        assertThat(partial.muteLikes()).isTrue();
        assertThat(partial.muteSystem()).isTrue();

        // Muted types do not insert rows or outbox events.
        recordType(service, RECIPIENT, "FORUM_REPLY", ACTOR, "muted-r:" + UUID.randomUUID());
        recordType(service, RECIPIENT, "FORUM_REPLY_LIKE", ACTOR, "muted-l:" + UUID.randomUUID());
        recordType(service, RECIPIENT, "ARTICLE_LIKE", ACTOR, "muted-al:" + UUID.randomUUID());
        recordType(service, RECIPIENT, "ARTICLE_COMMENT_LIKE", ACTOR, "muted-acl:" + UUID.randomUUID());
        recordSystem(service, RECIPIENT, "muted-sys:" + UUID.randomUUID());
        assertThat(notificationCount()).isZero();
        assertThat(outboxCount()).isZero();

        // Unmuted category still delivers.
        recordType(service, RECIPIENT, "FORUM_MENTION", ACTOR, "unmuted-m:" + UUID.randomUUID());
        assertThat(notificationCount()).isEqualTo(1);
        assertThat(outboxCount()).isEqualTo(1);

        // Critical moderation and commerce alerts bypass muteSystem=true.
        recordType(service, RECIPIENT, "MODERATION_SANCTION_MUTED", null, "crit-mod:" + UUID.randomUUID());
        recordType(service, RECIPIENT, "ORDER_REFUNDED", null, "crit-order:" + UUID.randomUUID());
        assertThat(notificationCount()).isEqualTo(3);
        assertThat(outboxCount()).isEqualTo(3);
        assertThat(service.unreadCounts(RECIPIENT).total()).isEqualTo(3);
        assertThat(service.unreadCounts(RECIPIENT).systemUnreadCount()).isEqualTo(2);
        assertThat(service.unreadCounts(RECIPIENT).mentionsUnreadCount()).isEqualTo(1);
    }

    private void record(NotificationService target, long recipient, String key) {
        target.record(recipient, "MENTION", ACTOR, "TOPIC", "42", Map.of("title", "Snapshot"), key);
    }

    private void recordType(NotificationService target, long recipient, String type, Long actorId, String key) {
        target.record(recipient, type, actorId, "TOPIC", "42", Map.of("title", "Snapshot"), key);
    }

    private void recordSystem(NotificationService target, long recipient, String key) {
        target.record(recipient, "SYSTEM_ALERT", null, "ORDER", "99", Map.of("title", "System notice"), key);
    }

    private NotificationService proxied(NotificationEventPort port) {
        var factory = new ProxyFactory(new NotificationService(persistence, port, accounts));
        factory.setProxyTargetClass(true);
        factory.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        return (NotificationService) factory.getProxy();
    }

    private int notificationCount() {
        return jdbc.queryForObject("SELECT count(*) FROM message.notification WHERE user_id IN (?,?)",
                Integer.class, RECIPIENT, OTHER);
    }

    private int outboxCount() {
        return jdbc.queryForObject("""
                SELECT count(*) FROM message.outbox_event
                WHERE aggregate_type='NOTIFICATION' AND payload->>'userId' IN (?,?)
                """, Integer.class, Long.toString(RECIPIENT), Long.toString(OTHER));
    }
}
