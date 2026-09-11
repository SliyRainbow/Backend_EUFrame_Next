package com.eypasoft.euframe.message.chat.adapter.in.web.dto;

import com.eypasoft.euframe.message.chat.adapter.out.persistence.ChatMessage;

import java.time.Instant;

public record ChatMessageDTO(
        Long id,
        Long senderId,
        Long receiverId,
        String content,
        Integer type,
        Integer status,
        Instant createdAt,
        String clientId
) {
    public static ChatMessageDTO from(ChatMessage entity) {
        return from(entity, null);
    }

    public static ChatMessageDTO from(ChatMessage entity, String clientId) {
        return new ChatMessageDTO(
                entity.getId(),
                entity.getSenderId(),
                entity.getReceiverId(),
                entity.getContent(),
                entity.getType(),
                entity.getStatus(),
                entity.getCreatedAt(),
                clientId
        );
    }
}
