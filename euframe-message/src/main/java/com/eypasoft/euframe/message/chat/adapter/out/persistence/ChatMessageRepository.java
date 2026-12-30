package com.eypasoft.euframe.message.chat.adapter.out.persistence;

import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ChatMessageRepository extends JpaRepository<ChatMessage, Long> {

    Optional<ChatMessage> findBySenderIdAndReceiverIdAndClientId(long senderId, long receiverId, String clientId);

    /**
     * 分页加载与某用户的历史消息（按时间倒序，前端反转后正序展示）。
     * 使用 Pageable 避免一次性 ORDER BY ASC 全拉。
     */
    @Query("""
        SELECT m FROM ChatMessage m
        WHERE ((m.senderId = :userA AND m.receiverId = :userB)
           OR (m.senderId = :userB AND m.receiverId = :userA))
          AND (:beforeId IS NULL OR m.id < :beforeId)
        ORDER BY m.id DESC
        """)
    Page<ChatMessage> findHistoryPage(
            @Param("userA") Long userA,
            @Param("userB") Long userB,
            @Param("beforeId") Long beforeId,
            Pageable pageable
    );

    /**
     * 会话分页：先在 message.chat_conversation_summary 索引上按最近消息 ID 倒序分页，
     * 再按本页 ID 回表关联 message.chat_message，避免对历史消息全量 GROUP BY 聚合。
     */
    @Query(value = """
        SELECT m.*
        FROM (
            SELECT s.last_message_id
            FROM message.chat_conversation_summary s
            WHERE s.user_id = :userId
              AND s.hidden_at IS NULL
            ORDER BY s.last_message_id DESC
            LIMIT :limit OFFSET :offset
        ) recent
        INNER JOIN message.chat_message m ON m.id = recent.last_message_id
        ORDER BY recent.last_message_id DESC
        """, nativeQuery = true)
    List<ChatMessage> findRecentConversations(@Param("userId") Long userId,
                                            @Param("offset") long offset, @Param("limit") int limit);

    /**
     * 一次性把当前用户与多个对方的未读数全部拿回（聚合）。
     * 返回 Object[]: [otherUserId(Long), unreadCount(Long)]
     */
    @Query("""
        SELECT m.senderId, COUNT(m.id)
        FROM ChatMessage m
        WHERE m.receiverId = :currentUserId
          AND m.status < 2
          AND m.senderId IN :otherIds
        GROUP BY m.senderId
        """)
    List<Object[]> countUnreadGroupedBySender(
            @Param("currentUserId") Long currentUserId,
            @Param("otherIds") List<Long> otherIds
    );

    /**
     * 全局未读总数：用于顶栏角标。
     */
    @Query("SELECT COUNT(m.id) FROM ChatMessage m WHERE m.receiverId = :currentUserId AND m.status < 2")
    long countUnreadTotal(@Param("currentUserId") Long currentUserId);

    @Modifying
    @Query("UPDATE ChatMessage m SET m.status = 2 WHERE m.id = :messageId AND m.receiverId = :receiverId AND m.status < 2")
    int markMessageAsRead(@Param("messageId") Long messageId, @Param("receiverId") Long receiverId);

}
