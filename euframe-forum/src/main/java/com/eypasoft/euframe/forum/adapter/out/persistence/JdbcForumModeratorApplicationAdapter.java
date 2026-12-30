package com.eypasoft.euframe.forum.adapter.out.persistence;

import com.eypasoft.euframe.forum.application.port.out.ForumModeratorApplicationPort;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public class JdbcForumModeratorApplicationAdapter implements ForumModeratorApplicationPort {

    private static final String SELECT = """
            SELECT a.id, a.board_id, b.slug AS board_slug, b.name AS board_name,
                   a.user_id, a.reason, a.status, a.handled_by, a.handled_at, a.handled_note, a.created_at
            FROM forum.moderator_application a
            JOIN forum.board b ON b.id = a.board_id
            """;

    private static final RowMapper<ApplicationRow> ROW_MAPPER = JdbcForumModeratorApplicationAdapter::mapRow;

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcForumModeratorApplicationAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<Long> submit(long boardId, long userId, String reason) {
        // 待处理申请的部分唯一索引会挡住重复提交，这里靠 ON CONFLICT 静默返回空
        return jdbc.query("""
                        INSERT INTO forum.moderator_application (board_id, user_id, reason)
                        VALUES (:boardId, :userId, :reason)
                        ON CONFLICT DO NOTHING
                        RETURNING id
                        """, Map.of("boardId", boardId, "userId", userId, "reason", reason),
                (rs, i) -> rs.getLong(1)).stream().findFirst();
    }

    @Override
    public boolean hasPending(long boardId, long userId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM forum.moderator_application
                     WHERE board_id = :boardId AND user_id = :userId AND status = 'PENDING'
                )
                """, Map.of("boardId", boardId, "userId", userId), Boolean.class));
    }

    @Override
    public List<ApplicationRow> list(String status, int limit) {
        MapSqlParameterSource params = new MapSqlParameterSource("limit", limit);
        String filter = "";
        if (status != null && !status.isBlank()) {
            filter = " WHERE a.status = :status";
            params.addValue("status", status);
        }
        return jdbc.query(SELECT + filter + " ORDER BY a.created_at, a.id LIMIT :limit", params, ROW_MAPPER);
    }

    @Override
    public long count(String status) {
        MapSqlParameterSource params = new MapSqlParameterSource();
        String sql = "SELECT COUNT(*) FROM forum.moderator_application";
        if (status != null && !status.isBlank()) {
            sql += " WHERE status = :status";
            params.addValue("status", status);
        }
        Long total = jdbc.queryForObject(sql, params, Long.class);
        return total == null ? 0L : total;
    }

    @Override
    public Optional<ApplicationRow> findById(long id) {
        return jdbc.query(SELECT + " WHERE a.id = :id", Map.of("id", id), ROW_MAPPER).stream().findFirst();
    }

    @Override
    public boolean handle(long id, String status, long operatorId, String note) {
        return jdbc.update("""
                UPDATE forum.moderator_application
                   SET status = :status, handled_by = :operatorId,
                       handled_at = CURRENT_TIMESTAMP, handled_note = :note
                 WHERE id = :id AND status = 'PENDING'
                """, new MapSqlParameterSource("id", id)
                .addValue("status", status)
                .addValue("operatorId", operatorId)
                .addValue("note", note)) > 0;
    }

    private static ApplicationRow mapRow(ResultSet rs, int rowNum) throws SQLException {
        long handledBy = rs.getLong("handled_by");
        boolean handled = !rs.wasNull();
        return new ApplicationRow(
                rs.getLong("id"),
                rs.getLong("board_id"),
                rs.getString("board_slug"),
                rs.getString("board_name"),
                rs.getLong("user_id"),
                rs.getString("reason"),
                rs.getString("status"),
                handled ? handledBy : null,
                JdbcForumBoardAdapter.instant(rs, "handled_at"),
                rs.getString("handled_note"),
                JdbcForumBoardAdapter.instant(rs, "created_at")
        );
    }
}
