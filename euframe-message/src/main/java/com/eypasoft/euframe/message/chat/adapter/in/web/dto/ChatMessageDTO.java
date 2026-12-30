package com.eypasoft.euframe.message.chat.adapter.in.web.dto;

import com.eypasoft.euframe.message.chat.application.query.ChatMessageView;

import java.time.Instant;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;

public record ChatMessageDTO(
        @JsonSerialize(using = ToStringSerializer.class) Long id,
        @JsonSerialize(using = ToStringSerializer.class) Long senderId,
        @JsonSerialize(using = ToStringSerializer.class) Long receiverId,
        String content,
        Integer type,
        Integer status,
        Instant createdAt,
        String clientId,
        @JsonSerialize(using = ToStringSerializer.class) Long mediaAssetId,
        Instant recalledAt
) {
    public static ChatMessageDTO from(ChatMessageView message) {
        return from(message, null);
    }

    public static ChatMessageDTO from(ChatMessageView message, Long viewerId) {
        return new ChatMessageDTO(
                message.id(),
                message.senderId(),
                message.receiverId(),
                message.content(),
                message.type(),
                message.status(),
                message.createdAt(),
                message.senderId().equals(viewerId) ? message.clientId() : null,
                message.mediaAssetId(),
                message.recalledAt()
        );
    }
}
