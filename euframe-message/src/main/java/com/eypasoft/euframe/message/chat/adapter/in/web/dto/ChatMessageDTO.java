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
        String clientId
) {
    public static ChatMessageDTO from(ChatMessageView message) {
        return new ChatMessageDTO(
                message.id(),
                message.senderId(),
                message.receiverId(),
                message.content(),
                message.type(),
                message.status(),
                message.createdAt(),
                null
        );
    }
}
