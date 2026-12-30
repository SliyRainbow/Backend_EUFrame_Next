package com.eypasoft.euframe.message.chat.adapter.out.realtime;

import com.eypasoft.euframe.message.chat.application.port.out.ChatMessageEventPort;
import com.eypasoft.euframe.message.chat.application.query.ChatMessageView;
import com.eypasoft.euframe.message.realtime.RealtimeEventConsumer;
import com.eypasoft.euframe.message.realtime.RealtimeEventPayloads;
import com.eypasoft.euframe.message.realtime.RealtimeOutboxService;
import org.springframework.stereotype.Component;

@Component
public class ChatMessageOutboxAdapter implements ChatMessageEventPort {
    private final RealtimeOutboxService outbox;

    public ChatMessageOutboxAdapter(RealtimeOutboxService outbox) { this.outbox = outbox; }

    @Override
    public void created(ChatMessageView message, long senderId, String clientId) {
        outbox.enqueue("CHAT_MESSAGE", String.valueOf(message.id()), RealtimeEventConsumer.PRIVATE_MESSAGE_CREATED,
                new RealtimeEventPayloads.PrivateMessageCreated(
                        RealtimeEventPayloads.PrivateMessagePayload.from(message), senderId, clientId));
    }

    @Override
    public void read(long senderId, long messageId) {
        outbox.enqueue("CHAT_MESSAGE", String.valueOf(messageId), RealtimeEventConsumer.PRIVATE_MESSAGE_READ,
                new RealtimeEventPayloads.MessageRead(senderId, messageId));
    }

    @Override
    public void conversationRead(long senderId, long readerId, Long readThroughId) {
        outbox.enqueue("CHAT_CONVERSATION", senderId + ":" + readerId, RealtimeEventConsumer.PRIVATE_CONVERSATION_READ,
                new RealtimeEventPayloads.ConversationRead(senderId, readerId, readThroughId));
    }

    @Override
    public void recalled(ChatMessageView message) {
        outbox.enqueue("CHAT_MESSAGE", String.valueOf(message.id()), RealtimeEventConsumer.PRIVATE_MESSAGE_RECALLED,
                new RealtimeEventPayloads.PrivateMessageRecalled(
                        RealtimeEventPayloads.PrivateMessagePayload.from(message)));
    }
}
