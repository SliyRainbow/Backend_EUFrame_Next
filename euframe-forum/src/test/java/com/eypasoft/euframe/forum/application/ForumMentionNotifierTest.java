package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.forum.application.port.out.ForumAuthorDirectoryPort;
import com.eypasoft.euframe.forum.application.port.out.ForumAuthorDirectoryPort.AuthorSummary;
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
    void notifiesEveryExistingMentionedUser() {
        stubExisting(11L, 12L);

        notifier.notifyMentions(mention(11) + mention(12), ACTOR, TOPIC_ID, "TOPIC:42", PAYLOAD, Set.of());

        ArgumentCaptor<ForumNotification> captor = ArgumentCaptor.forClass(ForumNotification.class);
        verify(notifications, times(2)).publish(captor.capture());
        assertEquals(List.of(11L, 12L),
                captor.getAllValues().stream().map(ForumNotification::recipientId).toList());
        assertEquals(ForumNotificationPort.TYPE_MENTION, captor.getAllValues().getFirst().type());
    }

    @Test
    void skipsUsersThatNoLongerExist() {
        // 12 已注销 / 或 id 是伪造的
        stubExisting(11L);

        notifier.notifyMentions(mention(11) + mention(12), ACTOR, TOPIC_ID, "TOPIC:42", PAYLOAD, Set.of());

        ArgumentCaptor<ForumNotification> captor = ArgumentCaptor.forClass(ForumNotification.class);
        verify(notifications).publish(captor.capture());
        assertEquals(11L, captor.getValue().recipientId());
    }

    @Test
    void neverNotifiesTheAuthorForMentioningThemselves() {
        stubExisting(ACTOR);

        notifier.notifyMentions(mention((int) ACTOR), ACTOR, TOPIC_ID, "TOPIC:42", PAYLOAD, Set.of());

        verifyNoInteractions(notifications);
    }

    @Test
    void doesNotDoubleNotifyPeopleTheReplyRulesAlreadyReached() {
        stubExisting(11L, 12L);

        notifier.notifyMentions(mention(11) + mention(12), ACTOR, TOPIC_ID, "REPLY:9", PAYLOAD, Set.of(11L));

        ArgumentCaptor<ForumNotification> captor = ArgumentCaptor.forClass(ForumNotification.class);
        verify(notifications).publish(captor.capture());
        assertEquals(12L, captor.getValue().recipientId(), "楼层作者已经收过回帖通知，不该再收一条 @");
    }

    @Test
    void carriesADedupeKeyScopedToTheSourceContent() {
        stubExisting(11L);

        notifier.notifyMentions(mention(11), ACTOR, TOPIC_ID, "REPLY:9", PAYLOAD, Set.of());

        ArgumentCaptor<ForumNotification> captor = ArgumentCaptor.forClass(ForumNotification.class);
        verify(notifications).publish(captor.capture());
        String key = captor.getValue().dedupeKey();
        assertNotNull(key, "提及通知必须带去重键，编辑后重发不应刷屏");
        assertEquals(ForumNotificationPort.TYPE_MENTION + ":REPLY:9:11", key);
    }

    @Test
    void doesNothingWhenThereAreNoMentions() {
        notifier.notifyMentions("<p>没有提及</p>", ACTOR, TOPIC_ID, "TOPIC:42", PAYLOAD, Set.of());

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
