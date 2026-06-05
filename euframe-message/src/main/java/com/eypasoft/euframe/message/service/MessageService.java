package com.eypasoft.euframe.message.service;

import com.eypasoft.euframe.message.dto.ConversationDTO;
import com.eypasoft.euframe.message.entity.ChatMessage;
import com.eypasoft.euframe.message.repository.ChatMessageRepository;
import com.eypasoft.euframe.user.entity.User;
import com.eypasoft.euframe.user.repository.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 消息中心业务层：负责把仓储层的原始记录拼成给前端的 DTO。
 *
 * 设计要点：
 *   - 会话列表的对方用户与未读计数，通过两次批量查询完成，避免 N+1。
 *   - 写操作的事务边界放在 service 上，repository 不再自带 @Transactional。
 *   - 历史消息走分页（按 id DESC 拉，前端反转后正序展示）。
 */
@Service
public class MessageService {

    private static final int DEFAULT_HISTORY_PAGE_SIZE = 30;

    @Autowired
    private ChatMessageRepository chatMessageRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private SimpMessagingTemplate messagingTemplate;

    /**
     * 拉取当前用户的会话列表（每个对话方只取最近一条 + 该方向上的未读数）。
     */
    @Transactional(readOnly = true)
    public List<ConversationDTO> listConversations(Long currentUserId) {
        List<ChatMessage> latest = chatMessageRepository.findRecentConversations(currentUserId);
        if (latest.isEmpty()) return List.of();

        // 1. 收集所有对方 id（保持插入顺序，便于直接遵循 latest 的时间倒序）
        Set<Long> otherIds = new LinkedHashSet<>();
        for (ChatMessage msg : latest) {
            Long otherId = msg.getSenderId().equals(currentUserId) ? msg.getReceiverId() : msg.getSenderId();
            otherIds.add(otherId);
        }

        // 2. 批量加载用户与未读数（两次 IN 查询）
        Map<Long, User> userMap = new HashMap<>();
        for (User u : userRepository.findAllById(otherIds)) {
            userMap.put(u.getId(), u);
        }
        Map<Long, Long> unreadMap = new HashMap<>();
        for (Object[] row : chatMessageRepository.countUnreadGroupedBySender(currentUserId, new ArrayList<>(otherIds))) {
            unreadMap.put((Long) row[0], (Long) row[1]);
        }

        // 3. 拼 DTO
        List<ConversationDTO> result = new ArrayList<>(latest.size());
        for (ChatMessage msg : latest) {
            Long otherId = msg.getSenderId().equals(currentUserId) ? msg.getReceiverId() : msg.getSenderId();
            ConversationDTO dto = new ConversationDTO();
            dto.setOtherUserId(otherId);
            dto.setLastMessage(msg.getContent());
            dto.setTime(msg.getCreatedAt());

            User other = userMap.get(otherId);
            if (other != null) {
                String displayName = (other.getNickname() != null && !other.getNickname().isEmpty())
                        ? other.getNickname()
                        : other.getUsername();
                dto.setOtherUserName(displayName);
                dto.setOtherUserAvatar(other.getAvatar() != null ? other.getAvatar() : "");
            } else {
                // 用户已被注销 / 删除，给一个稳定占位
                dto.setOtherUserName("用户 " + otherId);
                dto.setOtherUserAvatar("");
            }

            dto.setUnreadCount(unreadMap.getOrDefault(otherId, 0L).intValue());
            result.add(dto);
        }
        return result;
    }

    /**
     * 当前用户的全局未读总数（顶栏角标用）。
     */
    @Transactional(readOnly = true)
    public long countUnreadTotal(Long currentUserId) {
        return chatMessageRepository.countUnreadTotal(currentUserId);
    }

    /**
     * 与某用户的历史消息（分页）。返回的 List 已按时间正序，方便前端直接渲染。
     */
    @Transactional(readOnly = true)
    public Page<ChatMessage> historyWithUser(Long currentUserId, Long otherUserId, int page, int size) {
        int safePage = Math.max(0, page);
        int safeSize = size <= 0 ? DEFAULT_HISTORY_PAGE_SIZE : Math.min(size, 100);
        return chatMessageRepository.findHistoryPage(
                currentUserId, otherUserId, PageRequest.of(safePage, safeSize)
        );
    }

    /**
     * 把与某用户的整段未读全部标已读，返回受影响数量。
     *
     * 关键点：事务提交后通过 WebSocket 把"被标已读的消息 id 列表"推回给原发送方
     * （otherUserId），让 A 端 UI 立刻把这些消息升级到「已读」状态——否则发送方要重开
     * 会话才能看到状态刷新。
     *
     * 推送目的地：/user/queue/read-bulk
     * Payload   ：List&lt;Long&gt;（消息 id 列表）
     *
     * 用 TransactionSynchronization 的 afterCommit 而不是直接在方法体里发，是为了
     * 避免事务还没提交时就推送给对方，对方那一端读 status 还会读到旧值。
     */
    @Transactional
    public int markConversationAsRead(Long currentUserId, Long otherUserId) {
        // 先把"会被改成已读"的消息 id 拉出来，否则 update 完就拿不回了
        List<Long> ids = chatMessageRepository.findUnreadIdsBySenderAndReceiver(otherUserId, currentUserId);
        int affected = chatMessageRepository.markConversationAsRead(otherUserId, currentUserId);

        if (!ids.isEmpty()) {
            // 拷贝一份引用，避免 lambda 在某些 JVM 实现里持有外部可变引用
            List<Long> snapshot = new ArrayList<>(ids);
            Long senderId = otherUserId;
            // afterCommit 钩子：事务提交成功后再通知，保证对方查 DB 时拿到的是新状态
            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        messagingTemplate.convertAndSendToUser(
                                String.valueOf(senderId),
                                "/queue/read-bulk",
                                snapshot
                        );
                    }
                });
            } else {
                // 没有活跃事务的兜底（一般不会走到，留个稳妥路径）
                messagingTemplate.convertAndSendToUser(
                        String.valueOf(senderId),
                        "/queue/read-bulk",
                        snapshot
                );
            }
        }
        return affected;
    }
}
