package com.eypasoft.euframe.message.chat.adapter.in.web.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import com.eypasoft.euframe.message.chat.application.command.SendPrivateMessage;

public record SendChatMessageRequest(
        @NotNull @Positive Long receiverId,
        @Size(max = 2000) String content,
        @Size(max = 64)
        @Pattern(regexp = "^[A-Za-z0-9:_-]*$", message = "clientId 格式不合法")
        String clientId,
        @Positive Long mediaAssetId
) {
    public SendChatMessageRequest(Long receiverId, String content, String clientId) {
        this(receiverId, content, clientId, null);
    }

    public SendPrivateMessage toCommand() {
        return new SendPrivateMessage(receiverId, content, clientId, mediaAssetId);
    }
}
