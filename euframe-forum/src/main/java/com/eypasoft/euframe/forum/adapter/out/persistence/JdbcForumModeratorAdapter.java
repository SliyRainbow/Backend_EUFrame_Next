package com.eypasoft.euframe.forum.adapter.out.persistence;

import com.eypasoft.euframe.forum.application.port.out.ForumModeratorPersistencePort;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

@Repository
public class JdbcForumModeratorAdapter implements ForumModeratorPersistencePort {

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcForumModeratorAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean isModerator(long boardId, long userId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM forum.board_moderator WHERE board_id = :boardId AND user_id = :userId
                )
                """, Map.of("boardId", boardId, "userId", userId), Boolean.class));
    }

    @Override
    public List<Long> boardIdsOf(long userId) {
        return jdbc.queryForList(
                "SELECT board_id FROM forum.board_moderator WHERE user_id = :userId",
                Map.of("userId", userId), Long.class);
    }

    @Override
    public List<ModeratorRow> listByBoard(long boardId) {
        return jdbc.query("""
                SELECT board_id, user_id, granted_by, granted_at
                FROM forum.board_moderator WHERE board_id = :boardId
                ORDER BY granted_at
                """, Map.of("boardId", boardId), (rs, rowNumber) -> new ModeratorRow(
                rs.getLong("board_id"), rs.getLong("user_id"), rs.getLong("granted_by"),
                rs.getObject("granted_at", OffsetDateTime.class).toInstant()));
    }

    @Override
    public boolean grant(long boardId, long userId, long grantedBy) {
        return jdbc.update("""
                INSERT INTO forum.board_moderator (board_id, user_id, granted_by)
                VALUES (:boardId, :userId, :grantedBy)
                ON CONFLICT (board_id, user_id) DO NOTHING
                """, Map.of("boardId", boardId, "userId", userId, "grantedBy", grantedBy)) > 0;
    }

    @Override
    public boolean revoke(long boardId, long userId) {
        return jdbc.update(
                "DELETE FROM forum.board_moderator WHERE board_id = :boardId AND user_id = :userId",
                Map.of("boardId", boardId, "userId", userId)) > 0;
    }
}
