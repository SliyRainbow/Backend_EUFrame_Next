package com.eypasoft.euframe.message.realtime;

import com.eypasoft.euframe.message.danmaku.adapter.in.web.dto.VideoEpisodeDanmakuView;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class RealtimeEventConsumerTest {

    @Test
    void readsNotificationEventsAlreadyPersistedWithNumericOrStringIds() {
        for (boolean legacyNumbers : new boolean[]{true, false}) {
            var notification = objectMapper.createObjectNode().put("type", "MENTION")
                    .put("targetType", "TOPIC").put("targetId", "7").put("read", false);
            if (legacyNumbers) {
                notification.put("id", Long.MAX_VALUE).put("actorId", 9007199254740993L);
            } else {
                notification.put("id", Long.toString(Long.MAX_VALUE)).put("actorId", "9007199254740993");
            }
            notification.putObject("payload").put("title", "Snapshot");
            var payload = objectMapper.createObjectNode().put("userId", 42);
            payload.set("notification", notification);
            var converted = objectMapper.convertValue(payload, RealtimeEventPayloads.NotificationCreated.class);
            org.junit.jupiter.api.Assertions.assertEquals(Long.toString(Long.MAX_VALUE), converted.notification().id());
            org.junit.jupiter.api.Assertions.assertEquals("9007199254740993", converted.notification().actorId());
            consumer.consume(new RealtimeEvent(UUID.randomUUID(), RealtimeEventConsumer.NOTIFICATION_CREATED, payload));
        }
        verify(messages, org.mockito.Mockito.times(2)).convertAndSendToUser(
                org.mockito.ArgumentMatchers.eq("42"), org.mockito.ArgumentMatchers.eq("/exchange/amq.direct/notifications"),
                org.mockito.ArgumentMatchers.any(com.eypasoft.euframe.message.notification.application.query.NotificationView.class));
    }

    @Test
    void keepsLegacyReadReceiptsCompatibleAndEmitsNewWatermarksAsExactStrings() {
        var legacy = objectMapper.createObjectNode().put("senderId", 42L);
        legacy.putArray("messageIds").add(Long.MAX_VALUE);
        consumer.consume(new RealtimeEvent(UUID.randomUUID(), RealtimeEventConsumer.PRIVATE_CONVERSATION_READ, legacy));
        verify(messages).convertAndSendToUser("42", "/exchange/amq.direct/read-bulk", java.util.List.of("9223372036854775807"));
        var next = new RealtimeEventPayloads.ConversationRead(42L, java.util.List.of(), 7L, Long.MAX_VALUE);
        consumer.consume(new RealtimeEvent(UUID.randomUUID(), RealtimeEventConsumer.PRIVATE_CONVERSATION_READ, objectMapper.valueToTree(next)));
        verify(messages).convertAndSendToUser("42", "/exchange/amq.direct/read-bulk",
                java.util.Map.of("readerId", "7", "readThroughId", "9223372036854775807"));
    }

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final SimpMessagingTemplate messages = mock(SimpMessagingTemplate.class);
    private final RealtimeEventConsumer consumer = new RealtimeEventConsumer(messages, objectMapper);

    @Test
    void dispatchesDanmakuToEpisodeTopic() {
        VideoEpisodeDanmakuView danmaku = new VideoEpisodeDanmakuView(
                "message-1", "42", "9", "hello", 1.25, "#FFFFFF", 1);
        var payload = new RealtimeEventPayloads.DanmakuCreated(42L, danmaku);
        RealtimeEvent event = new RealtimeEvent(
                UUID.randomUUID(), RealtimeEventConsumer.DANMAKU_CREATED, objectMapper.valueToTree(payload));

        consumer.consume(event);

        verify(messages).convertAndSend("/topic/video-episode.42", danmaku);
    }

    @Test
    void rejectsUnknownEventSoRabbitRoutesItToDeadLetterQueue() {
        RealtimeEvent event = new RealtimeEvent(
                UUID.randomUUID(), "UNKNOWN", objectMapper.createObjectNode());

        assertThrows(IllegalArgumentException.class, () -> consumer.consume(event));
    }
}
