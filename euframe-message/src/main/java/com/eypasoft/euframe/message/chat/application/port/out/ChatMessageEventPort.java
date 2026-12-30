package com.eypasoft.euframe.message.chat.application.port.out;

import com.eypasoft.euframe.message.chat.application.query.ChatMessageView;

/** Enqueues durable events in the same transaction as the message or read transition. */
public interface ChatMessageEventPort {
    void created(ChatMessageView message, long senderId, String clientId);
    void read(long senderId, long messageId);
    void conversationRead(long senderId, long readerId, Long readThroughId);
    void recalled(ChatMessageView message);
}
