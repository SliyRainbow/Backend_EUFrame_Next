package com.eypasoft.euframe.message.chat.adapter.out.persistence;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface ChatMessageRepository extends JpaRepository<ChatMessage, Long> {

    Optional<ChatMessage> findBySenderIdAndReceiverIdAndClientId(long senderId, long receiverId, String clientId);

    /**
     * 按规范化参与者对 (LEAST, GREATEST, id DESC) 切片加载最新历史消息（单次有序索引扫描，无 COUNT(*)）。
     */
    @Query(value = """
        SELECT m.*
        FROM message.chat_message m
        WHERE LEAST(m.sender_id, m.receiver_id) = :firstUserId
          AND GREATEST(m.sender_id, m.receiver_id) = :secondUserId
        ORDER BY m.id DESC
        LIMIT :limit OFFSET :offset
        """, nativeQuery = true)
    List<ChatMessage> findHistorySlice(
            @Param("firstUserId") long firstUserId,
            @Param("secondUserId") long secondUserId,
            @Param("offset") long offset,
            @Param("limit") int limit
    );

    /**
     * 按规范化参与者对与 beforeId 游标切片加载更早的历史消息，确保 id < :beforeId 直接落入索引条件。
     */
    @Query(value = """
        SELECT m.*
        FROM message.chat_message m
        WHERE LEAST(m.sender_id, m.receiver_id) = :firstUserId
          AND GREATEST(m.sender_id, m.receiver_id) = :secondUserId
          AND m.id < :beforeId
        ORDER BY m.id DESC
        LIMIT :limit OFFSET :offset
        """, nativeQuery = true)
    List<ChatMessage> findHistorySliceBefore(
            @Param("firstUserId") long firstUserId,
            @Param("secondUserId") long secondUserId,
            @Param("beforeId") long beforeId,
            @Param("offset") long offset,
            @Param("limit") int limit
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
     * 带筛选条件的会话分页：支持按未读 incoming 消息（status < 2）与关键词（匹配对方 ID 集合或未撤回最新消息内容）过滤。
     */
    @Query(value = """
        SELECT m.*
        FROM message.chat_conversation_summary s
        INNER JOIN message.chat_message m ON m.id = s.last_message_id
        WHERE s.user_id = :userId
          AND s.hidden_at IS NULL
          AND (
              NOT :unreadOnly
              OR EXISTS (
                  SELECT 1
                  FROM message.chat_message u
                  WHERE u.receiver_id = :userId
                    AND u.sender_id = s.peer_id
                    AND u.status < 2
              )
          )
          AND (
              CAST(:keywordPattern AS varchar) IS NULL
              OR (:hasMatchingPeers AND s.peer_id = ANY(CAST(:matchingPeerIds AS bigint[])))
              OR (m.recalled_at IS NULL AND m.content ILIKE CAST(:keywordPattern AS varchar) ESCAPE '\\')
          )
        ORDER BY s.last_message_id DESC
        LIMIT :limit OFFSET :offset
        """, nativeQuery = true)
    List<ChatMessage> findRecentConversationsFiltered(@Param("userId") Long userId,
                                                      @Param("unreadOnly") boolean unreadOnly,
                                                      @Param("keywordPattern") String keywordPattern,
                                                      @Param("hasMatchingPeers") boolean hasMatchingPeers,
                                                      @Param("matchingPeerIds") Long[] matchingPeerIds,
                                                      @Param("offset") long offset,
                                                      @Param("limit") int limit);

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
