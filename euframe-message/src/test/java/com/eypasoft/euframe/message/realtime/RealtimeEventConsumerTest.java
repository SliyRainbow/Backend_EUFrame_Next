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
