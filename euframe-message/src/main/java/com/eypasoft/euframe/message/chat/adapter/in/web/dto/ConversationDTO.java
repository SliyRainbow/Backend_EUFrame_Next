package com.eypasoft.euframe.message.chat.adapter.in.web.dto;

import lombok.Data;
import java.time.Instant;

@Data
public class ConversationDTO {
    private Long otherUserId;
    private String otherUserName;
    private String otherUserAvatar;
    private String lastMessage;
    private Instant time;
    private Integer unreadCount;
}
