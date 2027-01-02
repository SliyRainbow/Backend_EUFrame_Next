package com.eypasoft.euframe.message.chat.adapter.out.persistence;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.utils.SqlLikePatterns;
import com.eypasoft.euframe.message.chat.application.port.out.ChatMessagePersistencePort;
import com.eypasoft.euframe.message.chat.application.query.ChatMessageView;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public class JpaChatMessagePersistenceAdapter implements ChatMessagePersistencePort {
    private final ChatMessageRepository messages;
    private final ConversationReadRepository reads;

    public JpaChatMessagePersistenceAdapter(ChatMessageRepository messages, ConversationReadRepository reads) {
        this.messages = messages;
        this.reads = reads;
    }

    @Override
    public List<ChatMessageView> recentConversations(long userId, PageWindow page) {
        return messages.findRecentConversations(userId, page.offset(), page.size()).stream().map(this::view).toList();
    }

    @Override
    public List<ChatMessageView> recentConversations(long userId, String keyword, Collection<Long> matchingPeerIds,
                                                     boolean unreadOnly, PageWindow page) {
        String trimmed = keyword == null ? null : keyword.trim();
        String keywordPattern = (trimmed == null || trimmed.isEmpty())
                ? null
                : "%" + SqlLikePatterns.escape(trimmed) + "%";
        if (!unreadOnly && keywordPattern == null) {
            return recentConversations(userId, page);
        }
        Long[] peerIds = matchingPeerIds == null || matchingPeerIds.isEmpty()
                ? new Long[0]
                : matchingPeerIds.toArray(Long[]::new);
        return messages.findRecentConversationsFiltered(
                        userId, unreadOnly, keywordPattern, peerIds.length > 0, peerIds, page.offset(), page.size())
                .stream()
                .map(this::view)
                .toList();
    }

    @Override
    public Map<Long, Long> unreadBySender(long userId, Collection<Long> senderIds) {
        if (senderIds.isEmpty()) return Map.of();
        Map<Long, Long> counts = new HashMap<>();
        for (Object[] row : messages.countUnreadGroupedBySender(userId, new ArrayList<>(senderIds))) {
            counts.put(((Number) row[0]).longValue(), ((Number) row[1]).longValue());
        }
        return Map.copyOf(counts);
    }

    @Override
    public long unreadTotal(long userId) { return messages.countUnreadTotal(userId); }

    @Override
    public PageResult<ChatMessageView> history(long userId, long otherUserId, Long beforeId, PageWindow page) {
        // 触发 OffsetPaginationPolicy 深度分页偏移边界校验，防止恶意超大页码拖垮数据库
        long offset = page.offset();
        long firstUserId = Math.min(userId, otherUserId);
        long secondUserId = Math.max(userId, otherUserId);
        int probeLimit = page.size() + 1;
        List<ChatMessage> rows = beforeId == null
                ? messages.findHistorySlice(firstUserId, secondUserId, offset, probeLimit)
                : messages.findHistorySliceBefore(firstUserId, secondUserId, beforeId, offset, probeLimit);
        if (rows.isEmpty()) {
            return PageResult.empty(page.number(), page.size());
        }
        boolean hasMore = rows.size() > page.size();
        List<ChatMessageView> content = (hasMore ? rows.subList(0, page.size()) : rows).stream()
                .map(this::view)
                .toList();
        return PageResult.of(content, page, offset + content.size() + (hasMore ? 1L : 0L));
    }

    @Override
    public ChatMessageView append(long senderId, long receiverId, String encodedContent, String clientId,
                                  int type, Long mediaAssetId) {
        ChatMessage message = new ChatMessage();
        message.setSenderId(senderId);
        message.setReceiverId(receiverId);
        message.setClientId(clientId);
        message.setContent(encodedContent);
        message.setType(type);
        message.setStatus(1);
        message.setMediaAssetId(mediaAssetId);
        return view(messages.save(message));
    }

    @Override
    public Optional<ChatMessageView> findByClientId(long senderId, long receiverId, String clientId) {
        return messages.findBySenderIdAndReceiverIdAndClientId(senderId, receiverId, clientId).map(this::view);
    }

    @Override
    public Optional<ChatMessageView> find(long messageId) { return messages.findById(messageId).map(this::view); }

    @Override
    public ChatMessageView recall(long messageId, Instant recalledAt) {
        ChatMessage message = messages.findById(messageId).orElseThrow();
        message.setContent("");
        message.setMediaAssetId(null);
        message.setRecalledAt(recalledAt);
        return view(messages.saveAndFlush(message));
    }

    @Override
    public int markRead(long messageId, long receiverId) { return messages.markMessageAsRead(messageId, receiverId); }

    @Override
    public void lockConversation(long firstUserId, long secondUserId) { reads.lockConversation(firstUserId, secondUserId); }

    @Override
    public ReadReceipt markConversationRead(long senderId, long receiverId, long throughId) {
        var result = reads.markRead(senderId, receiverId, throughId);
        return new ReadReceipt(result.affected(), result.readThroughId());
    }

    @Override
    public void hideConversation(long userId, long peerId, Instant hiddenAt) {
        reads.hideConversation(userId, peerId, hiddenAt);
    }

    private ChatMessageView view(ChatMessage message) {
        return new ChatMessageView(message.getId(), message.getSenderId(), message.getReceiverId(), message.getContent(),
                message.getType(), message.getStatus(), message.getCreatedAt(), message.getClientId(),
                message.getMediaAssetId(), message.getRecalledAt());
    }
}
