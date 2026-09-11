package com.eypasoft.euframe.forum.adapter.out.persistence;

import com.eypasoft.euframe.forum.application.port.out.ForumModerationAuditPort;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Map;

@Repository
public class JdbcForumModerationAuditAdapter implements ForumModerationAuditPort {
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
}
