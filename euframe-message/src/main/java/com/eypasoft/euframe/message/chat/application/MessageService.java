package com.eypasoft.euframe.message.chat.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.utils.HtmlEscapeUtil;
import com.eypasoft.euframe.message.chat.adapter.in.web.dto.ChatMessageDTO;
import com.eypasoft.euframe.message.chat.adapter.in.web.dto.ConversationDTO;
import com.eypasoft.euframe.message.chat.adapter.in.web.dto.SendChatMessageRequest;
import com.eypasoft.euframe.message.chat.adapter.out.persistence.ChatMessage;
import com.eypasoft.euframe.message.realtime.RealtimeEventConsumer;
import com.eypasoft.euframe.message.realtime.RealtimeEventPayloads;
import com.eypasoft.euframe.message.realtime.RealtimeOutboxService;
import com.eypasoft.euframe.message.chat.adapter.out.persistence.ChatMessageRepository;
import com.eypasoft.euframe.message.chat.adapter.out.persistence.ConversationReadRepository;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class MessageService {

    private static final int DEFAULT_HISTORY_PAGE_SIZE = 30;
    private static final int MAX_HISTORY_PAGE_SIZE = 100;
    private static final int MAX_MESSAGE_LENGTH = 2000;

    private final ChatMessageRepository chatMessageRepository;
    private final IdentityAccountDirectory accounts;
    private final RealtimeOutboxService outbox;
    private final ConversationReadRepository conversationReads;

    public MessageService(
            ChatMessageRepository chatMessageRepository,
            IdentityAccountDirectory accounts,
            RealtimeOutboxService outbox, ConversationReadRepository conversationReads
    ) {
        this.chatMessageRepository = chatMessageRepository;
        this.accounts = accounts;
        this.outbox = outbox;
        this.conversationReads = conversationReads;
    }

    @Transactional(readOnly = true)
    public List<ConversationDTO> listConversations(Long currentUserId) {
        return listConversations(currentUserId, 0, 100);
    }

    @Transactional(readOnly = true)
    public List<ConversationDTO> listConversations(Long currentUserId, int page, int size) {
        int boundedSize = Math.max(1, Math.min(size, 100));
        List<ChatMessage> latest = chatMessageRepository.findRecentConversations(currentUserId,
                (long) Math.max(0, page) * boundedSize, boundedSize);
        if (latest.isEmpty()) return List.of();

        Set<Long> otherIds = new LinkedHashSet<>();
        for (ChatMessage message : latest) {
            otherIds.add(message.getSenderId().equals(currentUserId)
                    ? message.getReceiverId()
                    : message.getSenderId());
        }

        Map<Long, IdentityAccountView> users = accounts.findByIds(otherIds);
        Map<Long, Long> unreadCounts = new HashMap<>();
        for (Object[] row : chatMessageRepository.countUnreadGroupedBySender(currentUserId, new ArrayList<>(otherIds))) {
            unreadCounts.put((Long) row[0], (Long) row[1]);
        }

        List<ConversationDTO> result = new ArrayList<>(latest.size());
        for (ChatMessage message : latest) {
            Long otherId = message.getSenderId().equals(currentUserId)
                    ? message.getReceiverId()
                    : message.getSenderId();
            ConversationDTO dto = new ConversationDTO();
            dto.setOtherUserId(otherId);
            dto.setLastMessage(message.getContent());
            dto.setTime(message.getCreatedAt());

            IdentityAccountView other = users.get(otherId);
            if (other == null) {
                dto.setOtherUserName("用户 " + otherId);
                dto.setOtherUserAvatar("");
            } else {
                dto.setOtherUserName(other.nickname() != null && !other.nickname().isBlank()
                        ? other.nickname()
                        : other.username());
                dto.setOtherUserAvatar(other.avatar());
            }
            dto.setUnreadCount(unreadCounts.getOrDefault(otherId, 0L).intValue());
            result.add(dto);
        }
        return result;
    }

    @Transactional(readOnly = true)
    public long countUnreadTotal(Long currentUserId) {
        return chatMessageRepository.countUnreadTotal(currentUserId);
    }

    @Transactional(readOnly = true)
    public Page<ChatMessageDTO> historyWithUser(Long currentUserId, Long otherUserId, int page, int size, Long beforeId) {
        int safePage = Math.max(0, page);
        int safeSize = size <= 0 ? DEFAULT_HISTORY_PAGE_SIZE : Math.min(size, MAX_HISTORY_PAGE_SIZE);
        return chatMessageRepository.findHistoryPage(
                currentUserId,
                otherUserId,
                beforeId,
                PageRequest.of(safePage, safeSize)
        ).map(ChatMessageDTO::from);
    }

    @Transactional
    public void sendPrivateMessage(Long senderId, SendChatMessageRequest request) {
        String content = request.content() == null ? "" : request.content().trim();
        if (content.isEmpty() || content.length() > MAX_MESSAGE_LENGTH) {
            throw new BusinessException(400, "消息内容长度必须为 1 到 2000 个字符");
        }
        if (senderId.equals(request.receiverId())) {
            throw new BusinessException(400, "不能向自己发送私信");
        }
        if (!accounts.exists(request.receiverId())) {
            throw new BusinessException(404, "接收用户不存在");
        }

        conversationReads.lockConversation(senderId, request.receiverId());
        ChatMessage message = new ChatMessage();
        message.setSenderId(senderId);
        message.setReceiverId(request.receiverId());
        message.setContent(HtmlEscapeUtil.escape(content));
        message.setType(1);
        message.setStatus(1);
        ChatMessage saved = chatMessageRepository.save(message);

        outbox.enqueue(
                "CHAT_MESSAGE",
                String.valueOf(saved.getId()),
                RealtimeEventConsumer.PRIVATE_MESSAGE_CREATED,
                new RealtimeEventPayloads.PrivateMessageCreated(
                        ChatMessageDTO.from(saved), senderId, request.clientId())
        );
    }

    @Transactional
    public void markMessageAsRead(Long currentUserId, Long messageId) {
        int updated = chatMessageRepository.markMessageAsRead(messageId, currentUserId);
        if (updated == 0) return;

        ChatMessage message = chatMessageRepository.findById(messageId).orElse(null);
        if (message == null) return;
        outbox.enqueue(
                "CHAT_MESSAGE",
                String.valueOf(message.getId()),
                RealtimeEventConsumer.PRIVATE_MESSAGE_READ,
                new RealtimeEventPayloads.MessageRead(message.getSenderId(), message.getId())
        );
    }

    @Transactional
    public int markConversationAsRead(Long currentUserId, Long otherUserId) {
        conversationReads.lockConversation(currentUserId, otherUserId);
        var result = conversationReads.markRead(otherUserId, currentUserId);
        if (result.affected() > 0) {
            outbox.enqueue(
                    "CHAT_CONVERSATION",
                    otherUserId + ":" + currentUserId,
                    RealtimeEventConsumer.PRIVATE_CONVERSATION_READ,
                    new RealtimeEventPayloads.ConversationRead(otherUserId, List.of(), currentUserId, result.readThroughId())
            );
        }
        return result.affected();
    }

}
