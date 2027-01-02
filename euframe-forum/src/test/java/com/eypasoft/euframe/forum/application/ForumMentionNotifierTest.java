package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.forum.application.port.out.ForumAuthorDirectoryPort;
import com.eypasoft.euframe.common.model.AuthorSummary;
import com.eypasoft.euframe.forum.application.port.out.ForumNotificationPort;
import com.eypasoft.euframe.forum.application.port.out.ForumNotificationPort.ForumNotification;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ForumMentionNotifierTest {

    private static final long ACTOR = 7L;
    private static final long TOPIC_ID = 42L;
    private static final Map<String, String> PAYLOAD = Map.of("topicTitle", "标题");

    private ForumAuthorDirectoryPort authors;
    private ForumNotificationPort notifications;
    private ForumMentionNotifier notifier;

    @BeforeEach
    void setUp() {
        authors = mock(ForumAuthorDirectoryPort.class);
        notifications = mock(ForumNotificationPort.class);
        notifier = new ForumMentionNotifier(authors, notifications);
    }

    @Test
    @SuppressWarnings("unchecked")
    void notifiesEveryExistingMentionedUser() {
        stubExisting(11L, 12L);

        notifier.notifyMentions(mention(11) + mention(12), ACTOR, TOPIC_ID, "TOPIC:42", PAYLOAD, Set.of());

        ArgumentCaptor<List<ForumNotification>> captor = ArgumentCaptor.forClass(List.class);
        verify(notifications, times(1)).publishAll(captor.capture());
        List<ForumNotification> sent = captor.getValue();
        assertEquals(List.of(11L, 12L),
                sent.stream().map(ForumNotification::recipientId).toList());
        assertEquals(ForumNotificationPort.TYPE_MENTION, sent.getFirst().type());
    }

    @Test
    @SuppressWarnings("unchecked")
    void skipsUsersThatNoLongerExist() {
        // 12 已注销 / 或 id 是伪造的
        stubExisting(11L);

        notifier.notifyMentions(mention(11) + mention(12), ACTOR, TOPIC_ID, "TOPIC:42", PAYLOAD, Set.of());

        ArgumentCaptor<List<ForumNotification>> captor = ArgumentCaptor.forClass(List.class);
        verify(notifications).publishAll(captor.capture());
        assertEquals(List.of(11L), captor.getValue().stream().map(ForumNotification::recipientId).toList());
    }

    @Test
    void neverNotifiesTheAuthorForMentioningThemselves() {
        stubExisting(ACTOR);

        notifier.notifyMentions(mention((int) ACTOR), ACTOR, TOPIC_ID, "TOPIC:42", PAYLOAD, Set.of());

        verifyNoInteractions(notifications);
    }

    @Test
    @SuppressWarnings("unchecked")
    void doesNotDoubleNotifyPeopleTheReplyRulesAlreadyReached() {
        stubExisting(11L, 12L);

        notifier.notifyMentions(mention(11) + mention(12), ACTOR, TOPIC_ID, "REPLY:9", PAYLOAD, Set.of(11L));

        ArgumentCaptor<List<ForumNotification>> captor = ArgumentCaptor.forClass(List.class);
        verify(notifications).publishAll(captor.capture());
        assertEquals(List.of(12L), captor.getValue().stream().map(ForumNotification::recipientId).toList(),
                "楼层作者已经收过回帖通知，不该再收一条 @");
    }

    @Test
    @SuppressWarnings("unchecked")
    void carriesADedupeKeyScopedToTheSourceContent() {
        stubExisting(11L);

        notifier.notifyMentions(mention(11), ACTOR, TOPIC_ID, "REPLY:9", PAYLOAD, Set.of());

        ArgumentCaptor<List<ForumNotification>> captor = ArgumentCaptor.forClass(List.class);
        verify(notifications).publishAll(captor.capture());
        assertEquals(1, captor.getValue().size());
        String key = captor.getValue().getFirst().dedupeKey();
        assertNotNull(key, "提及通知必须带去重键，编辑后重发不应刷屏");
        assertEquals(ForumNotificationPort.TYPE_MENTION + ":REPLY:9:11", key);
    }

    @Test
    void doesNothingWhenThereAreNoMentions() {
        notifier.notifyMentions("<p>没有提及</p>", ACTOR, TOPIC_ID, "TOPIC:42", PAYLOAD, Set.of());

        verifyNoInteractions(authors, notifications);
    }

    @Test
    void buildMentionNotificationsReturnsDeduplicatedListWithoutPublishing() {
        stubExisting(ACTOR, 11L, 12L);

        List<ForumNotification> pending = notifier.buildMentionNotifications(
                mention((int) ACTOR) + mention(11) + mention(12) + mention(12) + mention(99),
                ACTOR, TOPIC_ID, "REPLY:9", PAYLOAD, Set.of(11L));

        assertEquals(List.of(12L), pending.stream().map(ForumNotification::recipientId).toList());
        assertEquals(ForumNotificationPort.TYPE_MENTION, pending.getFirst().type());
        assertEquals(ForumNotificationPort.TYPE_MENTION + ":REPLY:9:12", pending.getFirst().dedupeKey());
        verifyNoInteractions(notifications);
    }

    @Test
    void buildMentionNotificationsReturnsEmptyListWhenNoMentions() {
        List<ForumNotification> pending = notifier.buildMentionNotifications(
                "<p>没有提及</p>", ACTOR, TOPIC_ID, "REPLY:9", PAYLOAD, Set.of());

        assertEquals(List.of(), pending);
        verifyNoInteractions(authors, notifications);
    }

    private void stubExisting(Long... ids) {
        Map<Long, AuthorSummary> map = new java.util.LinkedHashMap<>();
        for (Long id : ids) map.put(id, new AuthorSummary(id, "用户" + id, ""));
        when(authors.findByIds(any())).thenReturn(map);
    }

    private static String mention(int userId) {
        return "<span data-mention=\"" + userId + "\">@某人</span>";
    }
}
