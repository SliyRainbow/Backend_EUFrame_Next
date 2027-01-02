package com.eypasoft.euframe.message.chat.application.port.in;

import java.util.Optional;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.message.chat.application.command.SendPrivateMessage;
import com.eypasoft.euframe.message.chat.application.query.ChatMessageView;
import com.eypasoft.euframe.message.chat.application.query.ConversationView;

import java.util.List;

public interface ChatMessageUseCase {
    default List<ConversationView> listConversations(Long currentUserId, int page, int size) {
        return listConversations(currentUserId, page, size, null, false);
    }

    List<ConversationView> listConversations(Long currentUserId, int page, int size, String keyword, boolean unreadOnly);
    long countUnreadTotal(Long currentUserId);
    PageResult<ChatMessageView> historyWithUser(Long currentUserId, Long otherUserId, int page, int size, Long beforeId);
    /** A replay returns its persisted message for a sender-only acknowledgement. New sends enqueue a durable broadcast. */
    Optional<ChatMessageView> sendPrivateMessage(Long senderId, SendPrivateMessage command);
    void markMessageAsRead(Long currentUserId, Long messageId);
    int markConversationAsRead(Long currentUserId, Long otherUserId, long throughId);
    ChatMessageView recallMessage(Long currentUserId, Long messageId);
    void hideConversation(Long currentUserId, Long otherUserId);
}
