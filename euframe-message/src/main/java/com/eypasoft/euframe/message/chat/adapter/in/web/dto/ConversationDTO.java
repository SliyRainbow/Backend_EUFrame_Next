package com.eypasoft.euframe.message.chat.adapter.in.web.dto;

import lombok.Data;
import java.time.Instant;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;

@Data
public class ConversationDTO {
    @JsonSerialize(using = ToStringSerializer.class)
    private Long otherUserId;
    private String otherUserName;
    private String otherUserAvatar;
    private String lastMessage;
    private Instant time;
    private Integer unreadCount;
}
