package com.eypasoft.euframe.message.chat.adapter.out.persistence;

import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;

/** One statement snapshot for the read transition and its bounded receipt. */
@Repository
public class ConversationReadRepository {
    private final NamedParameterJdbcTemplate jdbc;
    public ConversationReadRepository(NamedParameterJdbcTemplate jdbc) { this.jdbc = jdbc; }

    /** Lock before allocating a message ID, so read-through IDs also order commits within a conversation. */
    public void lockConversation(long first, long second) {
        String key = "euframe:conversation:" + Math.min(first, second) + ":" + Math.max(first, second);
        jdbc.queryForObject("SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(:key, 0))", Map.of("key", key), Integer.class);
    }

    public ReadResult markRead(long senderId, long receiverId, long throughId) {
        return jdbc.queryForObject("""
                WITH updated AS (
                    UPDATE message.chat_message SET status = 2
                    WHERE sender_id = :sender AND receiver_id = :receiver AND status < 2 AND id <= :throughId
                    RETURNING id
                ) SELECT count(*) AS affected, max(id) AS read_through FROM updated
                """, Map.of("sender", senderId, "receiver", receiverId, "throughId", throughId), (row, index) ->
                new ReadResult(row.getInt("affected"), row.getObject("read_through", Long.class)));
    }

    public void hideConversation(long userId, long peerId, Instant hiddenAt) {
        jdbc.update("""
                UPDATE message.chat_conversation_summary
                SET hidden_at = :hiddenAt
                WHERE user_id = :userId AND peer_id = :peerId
                """, Map.of("hiddenAt", Timestamp.from(hiddenAt), "userId", userId, "peerId", peerId));
        jdbc.update("""
                UPDATE message.chat_message
                SET status = 2
                WHERE sender_id = :peerId AND receiver_id = :userId AND status < 2
                """, Map.of("peerId", peerId, "userId", userId));
    }

    public record ReadResult(int affected, Long readThroughId) { }
}
