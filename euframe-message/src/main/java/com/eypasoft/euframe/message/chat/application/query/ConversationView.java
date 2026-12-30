package com.eypasoft.euframe.message.chat.application.query;

import java.time.Instant;

/** Latest message and unread count for one conversation participant. */
public record ConversationView(Long otherUserId, String otherUserName, String otherUserAvatar,
                               String lastMessage, Instant time, Integer unreadCount, Long lastMessageId,
                               Integer lastMessageType, Boolean lastMessageRecalled, Long lastMessageSenderId) {
    public ConversationView(Long otherUserId, String otherUserName, String otherUserAvatar,
                            String lastMessage, Instant time, Integer unreadCount, Long lastMessageId) {
        this(otherUserId, otherUserName, otherUserAvatar, lastMessage, time, unreadCount, lastMessageId,
                null, null, null);
    }
}
