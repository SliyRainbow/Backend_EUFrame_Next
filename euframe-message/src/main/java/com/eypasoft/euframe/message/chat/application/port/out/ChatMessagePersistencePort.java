package com.eypasoft.euframe.message.chat.application.port.out;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.message.chat.application.query.ChatMessageView;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Message facts and read transitions participate in the caller's database transaction. */
public interface ChatMessagePersistencePort {
    List<ChatMessageView> recentConversations(long userId, PageWindow page);
    default List<ChatMessageView> recentConversations(long userId, String keyword, Collection<Long> matchingPeerIds,
                                                      boolean unreadOnly, PageWindow page) {
        return recentConversations(userId, page);
    }
    Map<Long, Long> unreadBySender(long userId, Collection<Long> senderIds);
    long unreadTotal(long userId);
    PageResult<ChatMessageView> history(long userId, long otherUserId, Long beforeId, PageWindow page);
    ChatMessageView append(long senderId, long receiverId, String encodedContent, String clientId,
                           int type, Long mediaAssetId);
    Optional<ChatMessageView> findByClientId(long senderId, long receiverId, String clientId);
    Optional<ChatMessageView> find(long messageId);
    ChatMessageView recall(long messageId, Instant recalledAt);
    int markRead(long messageId, long receiverId);
    void lockConversation(long firstUserId, long secondUserId);
    ReadReceipt markConversationRead(long senderId, long receiverId, long throughId);
    void hideConversation(long userId, long peerId, Instant hiddenAt);

    record ReadReceipt(int affected, Long readThroughId) { }
}
