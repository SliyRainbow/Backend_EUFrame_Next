package com.eypasoft.euframe.message.realtime;

import com.eypasoft.euframe.message.chat.adapter.in.web.dto.ChatMessageDTO;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

@Component
public class RealtimeEventConsumer {

    public static final String PRIVATE_MESSAGE_CREATED = "PRIVATE_MESSAGE_CREATED";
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
            case PRIVATE_MESSAGE_READ -> messageRead(event);
            case PRIVATE_CONVERSATION_READ -> conversationRead(event);
            case DANMAKU_CREATED -> danmaku(event);
            case NOTIFICATION_CREATED -> notification(event);
            default -> throw new IllegalArgumentException("Unsupported realtime event type: " + event.eventType());
        }
    }

    private void notification(RealtimeEvent event) {
        RealtimeEventPayloads.NotificationCreated payload = objectMapper.convertValue(
                event.payload(), RealtimeEventPayloads.NotificationCreated.class);
        messages.convertAndSendToUser(String.valueOf(payload.userId()),
                "/exchange/amq.direct/notifications", payload.notification());
    }

    private void privateMessage(RealtimeEvent event) {
        RealtimeEventPayloads.PrivateMessageCreated payload = objectMapper.convertValue(
                event.payload(), RealtimeEventPayloads.PrivateMessageCreated.class);
        ChatMessageDTO message = payload.message();
        messages.convertAndSendToUser(
                String.valueOf(message.receiverId()),
                "/exchange/amq.direct/messages",
                message
        );
        messages.convertAndSendToUser(
                String.valueOf(payload.senderId()),
                "/exchange/amq.direct/messages",
                new ChatMessageDTO(message.id(), message.senderId(), message.receiverId(), message.content(),
                        message.type(), message.status(), message.createdAt(), payload.clientId())
        );
    }

    private void messageRead(RealtimeEvent event) {
        RealtimeEventPayloads.MessageRead payload = objectMapper.convertValue(
                event.payload(), RealtimeEventPayloads.MessageRead.class);
        messages.convertAndSendToUser(String.valueOf(payload.senderId()),
                "/exchange/amq.direct/read", String.valueOf(payload.messageId()));
    }

    private void conversationRead(RealtimeEvent event) {
        RealtimeEventPayloads.ConversationRead payload = objectMapper.convertValue(
                event.payload(), RealtimeEventPayloads.ConversationRead.class);
        Object receipt = payload.readThroughId() == null
                ? payload.messageIds().stream().map(String::valueOf).toList()
                : java.util.Map.of("readerId", String.valueOf(payload.readerId()),
                    "readThroughId", String.valueOf(payload.readThroughId()));
        messages.convertAndSendToUser(String.valueOf(payload.senderId()), "/exchange/amq.direct/read-bulk", receipt);
    }

    private void danmaku(RealtimeEvent event) {
        RealtimeEventPayloads.DanmakuCreated payload = objectMapper.convertValue(
                event.payload(), RealtimeEventPayloads.DanmakuCreated.class);
        messages.convertAndSend("/topic/video-episode." + payload.episodeId(), payload.danmaku());
    }
}
