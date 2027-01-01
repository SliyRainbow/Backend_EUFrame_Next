package com.eypasoft.euframe.message.realtime;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

@Component
public class RealtimeEventConsumer {

    public static final String PRIVATE_MESSAGE_CREATED = "PRIVATE_MESSAGE_CREATED";
    public static final String PRIVATE_MESSAGE_RECALLED = "PRIVATE_MESSAGE_RECALLED";
    public static final String PRIVATE_MESSAGE_READ = "PRIVATE_MESSAGE_READ";
    public static final String PRIVATE_CONVERSATION_READ = "PRIVATE_CONVERSATION_READ";
    public static final String DANMAKU_CREATED = "DANMAKU_CREATED";
    public static final String NOTIFICATION_CREATED = "NOTIFICATION_CREATED";

    private final SimpMessagingTemplate messages;
    private final ObjectMapper objectMapper;

    public RealtimeEventConsumer(SimpMessagingTemplate messages, ObjectMapper objectMapper) {
        this.messages = messages;
        this.objectMapper = objectMapper;
    }

    @RabbitListener(queues = RealtimeMessagingTopology.QUEUE)
    public void consume(RealtimeEvent event) {
        switch (event.eventType()) {
            case PRIVATE_MESSAGE_CREATED -> privateMessage(event);
            case PRIVATE_MESSAGE_RECALLED -> messageRecalled(event);
            case PRIVATE_MESSAGE_READ -> messageRead(event);
            case PRIVATE_CONVERSATION_READ -> conversationRead(event);
            case DANMAKU_CREATED -> danmaku(event);
            case NOTIFICATION_CREATED -> notification(event);
            default -> throw new IllegalArgumentException("Unsupported realtime event type: " + event.eventType());
        }
    }

    private <T> T convertPayload(RealtimeEvent event, Class<T> payloadType) {
        try {
            return objectMapper.convertValue(event.payload(), payloadType);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("Invalid realtime event payload for " + event.eventType(), exception);
        }
    }

    private void notification(RealtimeEvent event) {
        RealtimeEventPayloads.NotificationCreated payload = convertPayload(
                event, RealtimeEventPayloads.NotificationCreated.class);
        messages.convertAndSendToUser(String.valueOf(payload.userId()),
                "/exchange/amq.direct/notifications", payload.notification());
    }

    private void privateMessage(RealtimeEvent event) {
        RealtimeEventPayloads.PrivateMessageCreated payload = convertPayload(
                event, RealtimeEventPayloads.PrivateMessageCreated.class);
        RealtimeEventPayloads.PrivateMessagePayload message = payload.message();
        messages.convertAndSendToUser(
                String.valueOf(message.receiverId()),
                "/exchange/amq.direct/messages",
                message
        );
        messages.convertAndSendToUser(
                String.valueOf(payload.senderId()),
                "/exchange/amq.direct/messages",
                message.withClientId(payload.clientId())
        );
    }

    private void messageRecalled(RealtimeEvent event) {
        RealtimeEventPayloads.PrivateMessageRecalled payload = convertPayload(
                event, RealtimeEventPayloads.PrivateMessageRecalled.class);
        RealtimeEventPayloads.PrivateMessagePayload message = payload.message();
        messages.convertAndSendToUser(
                String.valueOf(message.receiverId()),
                "/exchange/amq.direct/messages",
                message
        );
        messages.convertAndSendToUser(
                String.valueOf(message.senderId()),
                "/exchange/amq.direct/messages",
                message
        );
    }

    private void messageRead(RealtimeEvent event) {
        RealtimeEventPayloads.MessageRead payload = convertPayload(
                event, RealtimeEventPayloads.MessageRead.class);
        messages.convertAndSendToUser(String.valueOf(payload.senderId()),
                "/exchange/amq.direct/read", String.valueOf(payload.messageId()));
    }

    private void conversationRead(RealtimeEvent event) {
        RealtimeEventPayloads.ConversationRead payload = convertPayload(
                event, RealtimeEventPayloads.ConversationRead.class);
        var receipt = java.util.Map.of("readerId", String.valueOf(payload.readerId()),
                "readThroughId", String.valueOf(payload.readThroughId()));
        messages.convertAndSendToUser(String.valueOf(payload.senderId()), "/exchange/amq.direct/read-bulk", receipt);
    }

    private void danmaku(RealtimeEvent event) {
        RealtimeEventPayloads.DanmakuCreated payload = convertPayload(
                event, RealtimeEventPayloads.DanmakuCreated.class);
        messages.convertAndSend("/topic/video-episode." + payload.episodeId(), payload.danmaku());
    }
}
