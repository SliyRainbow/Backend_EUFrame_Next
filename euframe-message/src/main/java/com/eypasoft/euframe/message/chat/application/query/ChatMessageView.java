package com.eypasoft.euframe.message.chat.application.query;

import java.time.Instant;

/** Stored message projection; browser identifiers are serialized by the transport adapter. */
public record ChatMessageView(Long id, Long senderId, Long receiverId, String content,
                              Integer type, Integer status, Instant createdAt, String clientId,
                              Long mediaAssetId, Instant recalledAt) {
    public ChatMessageView(Long id, Long senderId, Long receiverId, String content,
                           Integer type, Integer status, Instant createdAt, String clientId) {
        this(id, senderId, receiverId, content, type, status, createdAt, clientId, null, null);
    }
}
