package com.eypasoft.euframe.message.chat.application.port.in;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.message.chat.application.command.SendPrivateMessage;
import com.eypasoft.euframe.message.chat.application.query.ChatMessageView;
import com.eypasoft.euframe.message.chat.application.query.ConversationView;

import java.util.List;

public interface ChatMessageUseCase {
    List<ConversationView> listConversations(Long currentUserId);
    List<ConversationView> listConversations(Long currentUserId, int page, int size);
    long countUnreadTotal(Long currentUserId);
    PageResult<ChatMessageView> historyWithUser(Long currentUserId, Long otherUserId, int page, int size, Long beforeId);
    void sendPrivateMessage(Long senderId, SendPrivateMessage command);
    void markMessageAsRead(Long currentUserId, Long messageId);
    int markConversationAsRead(Long currentUserId, Long otherUserId);
}
