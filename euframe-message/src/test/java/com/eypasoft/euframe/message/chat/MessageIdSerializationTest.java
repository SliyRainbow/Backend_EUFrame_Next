package com.eypasoft.euframe.message.chat;

import com.eypasoft.euframe.message.chat.adapter.in.web.dto.ChatMessageDTO;
import com.eypasoft.euframe.message.chat.adapter.in.web.dto.ConversationDTO;
import com.eypasoft.euframe.message.chat.application.query.ChatMessageView;
import com.eypasoft.euframe.message.notification.application.query.NotificationView;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;

class MessageIdSerializationTest {
    @Test
    void idsStayExactAcrossHttpAndStompJsonWhileCountersRemainNumbers() throws Exception {
        var mapper = new ObjectMapper().findAndRegisterModules();
        var recalledAt = java.time.Instant.parse("2026-12-30T01:02:03Z");
        var chat = ChatMessageDTO.from(new ChatMessageView(Long.MAX_VALUE, 9007199254740993L, 42L, "hello", 2, 1,
                null, null, 9007199254740995L, recalledAt));
        var json = mapper.readTree(mapper.writeValueAsString(chat));
        assertThat(json.get("id").isTextual()).isTrue();
        assertThat(json.get("id").asText()).isEqualTo("9223372036854775807");
        assertThat(json.get("senderId").asText()).isEqualTo("9007199254740993");
        assertThat(json.get("mediaAssetId").isTextual()).isTrue();
        assertThat(json.get("mediaAssetId").asText()).isEqualTo("9007199254740995");
        assertThat(json.get("recalledAt").isNull()).isFalse();
        assertThat(json.get("status").isInt()).isTrue();
        assertThat(mapper.treeToValue(json, ChatMessageDTO.class)).isEqualTo(chat);
        var conversation = new ConversationDTO();
        conversation.setOtherUserId(Long.MAX_VALUE);
        conversation.setLastMessageId(9007199254740993L);
        conversation.setLastMessageType(2);
        conversation.setLastMessageRecalled(true);
        conversation.setLastMessageSenderId(9007199254740994L);
        conversation.setUnreadCount(3);
        var conversationJson = mapper.valueToTree(conversation);
        assertThat(conversationJson.get("otherUserId").isTextual()).isTrue();
        assertThat(conversationJson.get("lastMessageId").isTextual()).isTrue();
        assertThat(conversationJson.get("lastMessageId").asText()).isEqualTo("9007199254740993");
        assertThat(conversationJson.get("lastMessageType").isInt()).isTrue();
        assertThat(conversationJson.get("lastMessageType").asInt()).isEqualTo(2);
        assertThat(conversationJson.get("lastMessageRecalled").isBoolean()).isTrue();
        assertThat(conversationJson.get("lastMessageRecalled").asBoolean()).isTrue();
        assertThat(conversationJson.get("lastMessageSenderId").isTextual()).isTrue();
        assertThat(conversationJson.get("lastMessageSenderId").asText()).isEqualTo("9007199254740994");
        assertThat(conversationJson.get("unreadCount").isInt()).isTrue();
        var notice = new NotificationView(Long.toString(Long.MAX_VALUE), "MENTION", Long.toString(Long.MAX_VALUE), "a", "", "TOPIC", "1",
                Map.of(), false, null);
        assertThat(mapper.valueToTree(notice).get("actorId").isTextual()).isTrue();
    }
}
