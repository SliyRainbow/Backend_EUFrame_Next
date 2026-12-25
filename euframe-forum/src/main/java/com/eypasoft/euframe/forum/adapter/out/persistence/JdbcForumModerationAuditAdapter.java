package com.eypasoft.euframe.forum.adapter.out.persistence;

import com.eypasoft.euframe.forum.application.port.out.ForumModerationAuditPort;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicHistoryPort;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Map;

@Repository
public class JdbcForumModerationAuditAdapter implements ForumModerationAuditPort, ForumTopicHistoryPort {
    private final NamedParameterJdbcTemplate jdbc;

    public JdbcForumModerationAuditAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void append(String targetType, long targetId, long operatorId, String action, String detail) {
        jdbc.update("""
                INSERT INTO forum.moderation_event (target_type, target_id, operator_id, action, detail)
                VALUES (:targetType, :targetId, :operatorId, :action, :detail)
                """, Map.of("targetType", targetType, "targetId", targetId,
                "operatorId", operatorId, "action", action, "detail", detail == null ? "" : detail));
    }

    @Override
    public long countTopicEvents(long topicId) {
        return jdbc.queryForObject("""
                SELECT count(*) FROM forum.moderation_event
                WHERE target_type = 'TOPIC' AND target_id = :topicId
                """, Map.of("topicId", topicId), Long.class);
    }

    @Override
    public List<TopicEvent> listTopicEvents(long topicId, long offset, int limit) {
        return jdbc.query("""
                SELECT id, operator_id, action, detail, created_at
                FROM forum.moderation_event
                WHERE target_type = 'TOPIC' AND target_id = :topicId
                ORDER BY id DESC LIMIT :limit OFFSET :offset
                """, Map.of("topicId", topicId, "limit", limit, "offset", offset),
                (rs, row) -> new TopicEvent(rs.getLong("id"), rs.getLong("operator_id"),
                        rs.getString("action"), rs.getString("detail"), rs.getTimestamp("created_at").toInstant()));
    }
}
