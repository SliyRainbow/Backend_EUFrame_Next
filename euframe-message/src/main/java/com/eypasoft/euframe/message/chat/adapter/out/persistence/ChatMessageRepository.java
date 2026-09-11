package com.eypasoft.euframe.message.chat.adapter.out.persistence;

import com.eypasoft.euframe.message.chat.adapter.out.persistence.ChatMessage;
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

    /**
     * 分页加载与某用户的历史消息（按时间倒序，前端反转后正序展示）。
     * 使用 Pageable 避免一次性 ORDER BY ASC 全拉。
     */
    @Query("""
        SELECT m FROM ChatMessage m
        WHERE (m.senderId = :userA AND m.receiverId = :userB)
           OR (m.senderId = :userB AND m.receiverId = :userA)
        ORDER BY m.id DESC
        """)
    Page<ChatMessage> findHistoryPage(
            @Param("userA") Long userA,
            @Param("userB") Long userB,
            Pageable pageable
    );

    /**
     * 会话列表：每个对话方仅返回最近一条消息。
     * 使用 native query + window 友好的子查询，单查询拿全。
     */
    @Query(value = """
        SELECT m.* FROM message.chat_message m
        INNER JOIN (
            SELECT
                MAX(id) as max_id
            FROM message.chat_message
            WHERE sender_id = :userId OR receiver_id = :userId
            GROUP BY
                CASE
                    WHEN sender_id = :userId THEN receiver_id
                    ELSE sender_id
                END
        ) latest ON m.id = latest.max_id
        ORDER BY m.id DESC
        """, nativeQuery = true)
    List<ChatMessage> findRecentConversations(@Param("userId") Long userId);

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

    /**
     * 单会话未读数（保留给 ack / 单点查询用）。
     */
    @Query("SELECT COUNT(m) FROM ChatMessage m WHERE m.senderId = :senderId AND m.receiverId = :receiverId AND m.status < 2")
    long countUnread(@Param("senderId") Long senderId, @Param("receiverId") Long receiverId);

    @Modifying
    @Query("UPDATE ChatMessage m SET m.status = 2 WHERE m.id = :messageId AND m.receiverId = :receiverId AND m.status < 2")
    int markMessageAsRead(@Param("messageId") Long messageId, @Param("receiverId") Long receiverId);

    /**
     * 取出某会话内当前用户「作为接收方」尚未读的所有消息 id。
     * 用途：批量已读前先把待变更的消息 id 拉出来，便于事务提交后通过 WebSocket
     * 把每一条 id 推回给原发送方，让发送方 UI 把这些消息升级为「已读」。
     */
    @Query("""
        SELECT m.id FROM ChatMessage m
        WHERE m.senderId = :senderId AND m.receiverId = :receiverId AND m.status < 2
        """)
    List<Long> findUnreadIdsBySenderAndReceiver(
            @Param("senderId") Long senderId,
            @Param("receiverId") Long receiverId
    );

    @Modifying
    @Query("UPDATE ChatMessage m SET m.status = 2 WHERE m.senderId = :senderId AND m.receiverId = :receiverId AND m.status < 2")
    int markConversationAsRead(@Param("senderId") Long senderId, @Param("receiverId") Long receiverId);
}
