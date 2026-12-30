package com.eypasoft.euframe.message.chat.adapter.in.web.dto;

import lombok.Data;
import java.time.Instant;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import com.eypasoft.euframe.message.chat.application.query.ConversationView;

@Data
public class ConversationDTO {
    @JsonSerialize(using = ToStringSerializer.class)
    private Long otherUserId;
    private String otherUserName;
    private String otherUserAvatar;
    private String lastMessage;
    @JsonSerialize(using = ToStringSerializer.class)
    private Long lastMessageId;
    private Integer lastMessageType;
    private Boolean lastMessageRecalled;
    @JsonSerialize(using = ToStringSerializer.class)
    private Long lastMessageSenderId;
    private Instant time;
    private Integer unreadCount;

    public static ConversationDTO from(ConversationView view) {
        ConversationDTO dto = new ConversationDTO();
        dto.setOtherUserId(view.otherUserId());
        dto.setOtherUserName(view.otherUserName());
        dto.setOtherUserAvatar(view.otherUserAvatar());
        dto.setLastMessage(view.lastMessage());
        dto.setLastMessageId(view.lastMessageId());
        dto.setLastMessageType(view.lastMessageType());
        dto.setLastMessageRecalled(view.lastMessageRecalled());
        dto.setLastMessageSenderId(view.lastMessageSenderId());
        dto.setTime(view.time());
        dto.setUnreadCount(view.unreadCount());
        return dto;
    }
}
