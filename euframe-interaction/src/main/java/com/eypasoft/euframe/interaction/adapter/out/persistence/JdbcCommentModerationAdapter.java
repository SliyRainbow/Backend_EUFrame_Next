package com.eypasoft.euframe.interaction.adapter.out.persistence;

import com.eypasoft.euframe.interaction.application.port.in.ModerateCommentsUseCase;
import com.eypasoft.euframe.interaction.application.port.out.CommentModerationPort;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public class JdbcCommentModerationAdapter implements CommentModerationPort {

    private static final String SELECT = """
            SELECT c.id, c.article_id, a.title AS article_title, a.article_type, c.user_id,
                   g.author_name AS guest_author_name, c.parent_id,
                   (SELECT count(*) FROM interaction.comment r
                    WHERE r.parent_id = c.id AND r.status = 'VISIBLE') AS reply_count,
                   c.content_text, c.status, c.like_count, c.created_at, c.deleted_by, c.deleted_at, c.delete_reason
            FROM interaction.comment c
            JOIN content.article a ON a.id = c.article_id AND a.deleted_at IS NULL
            LEFT JOIN interaction.legacy_guest_attribution g ON g.comment_id = c.id
            """;

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcCommentModerationAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<CommentRow> find(ModerateCommentsUseCase.Query query, long offset, int limit) {
        Filter filter = filter(query);
        return jdbc.query(SELECT + filter.where() + """
                 ORDER BY c.created_at DESC, c.id DESC
                LIMIT :limit OFFSET :offset
                """, filter.parameters().addValue("limit", limit).addValue("offset", offset), this::row);
    }

    @Override
    public long count(ModerateCommentsUseCase.Query query) {
        Filter filter = filter(query);
        Long total = jdbc.queryForObject("""
                SELECT count(*)
                FROM interaction.comment c
                JOIN content.article a ON a.id = c.article_id AND a.deleted_at IS NULL
                """ + filter.where(), filter.parameters(), Long.class);
        return total == null ? 0L : total;
    }

    @Override
    public Optional<CommentRow> findById(long commentId) {
        return jdbc.query(SELECT + " WHERE c.id = :commentId", Map.of("commentId", commentId), this::row)
                .stream().findFirst();
    }

    /**
     * 先锁住要删的行、记下它们原来的状态，再一起改掉；评论数只减原本可见的那些。
     * 并发删同一条时后到的锁等前一个提交，再读到的已是 DELETED，不会重复递减。
     */
    @Override
    public DeletedThread deleteThread(long commentId, long moderatorId, String reason) {
        return jdbc.queryForObject("""
                WITH doomed AS (
                    SELECT c.id, c.article_id, c.status
                    FROM interaction.comment c
                    WHERE (c.id = :commentId OR c.parent_id = :commentId) AND c.status <> 'DELETED'
                    FOR UPDATE
                ), removed AS (
                    UPDATE interaction.comment c
                    SET status = 'DELETED', deleted_by = :moderatorId, deleted_at = CURRENT_TIMESTAMP,
                        delete_reason = :reason, updated_at = CURRENT_TIMESTAMP, version = c.version + 1
                    FROM doomed d
                    WHERE c.id = d.id
                    RETURNING d.article_id, d.status AS previous_status
                ), visible AS (
                    SELECT article_id, count(*) AS n FROM removed WHERE previous_status = 'VISIBLE' GROUP BY article_id
                ), counted AS (
                    UPDATE content.article_stat s
                    SET comment_count = GREATEST(0, s.comment_count - v.n), updated_at = CURRENT_TIMESTAMP
                    FROM visible v
                    WHERE s.article_id = v.article_id
                    RETURNING s.article_id
                )
                SELECT (SELECT count(*) FROM removed) AS deleted,
                       (SELECT COALESCE(sum(n), 0) FROM visible) AS visible
                """, new MapSqlParameterSource()
                .addValue("commentId", commentId)
                .addValue("moderatorId", moderatorId)
                .addValue("reason", reason), (rs, rowNumber) -> new DeletedThread(rs.getInt("deleted"), rs.getInt("visible")));
    }

    private static Filter filter(ModerateCommentsUseCase.Query query) {
        StringBuilder where = new StringBuilder(" WHERE c.status = :status");
        MapSqlParameterSource parameters = new MapSqlParameterSource("status", query.status().name());
        if (query.keyword() != null) {
            where.append(" AND c.content_text ILIKE :keyword ESCAPE '\\'");
            parameters.addValue("keyword", "%" + escapeLike(query.keyword()) + "%");
        }
        if (query.articleId() != null) {
            where.append(" AND c.article_id = :articleId");
            parameters.addValue("articleId", query.articleId());
        }
        if (query.userId() != null) {
            where.append(" AND c.user_id = :userId");
            parameters.addValue("userId", query.userId());
        }
        return new Filter(where.toString(), parameters);
    }

    private static String escapeLike(String keyword) {
        return keyword.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private CommentRow row(ResultSet rs, int rowNumber) throws SQLException {
        return new CommentRow(
                rs.getLong("id"), rs.getLong("article_id"), rs.getString("article_title"), rs.getString("article_type"),
                rs.getLong("user_id"), rs.getString("guest_author_name"), nullableLong(rs, "parent_id"),
                rs.getInt("reply_count"), rs.getString("content_text"),
                ModerateCommentsUseCase.Status.valueOf(rs.getString("status")), rs.getLong("like_count"),
                instant(rs, "created_at"), nullableLong(rs, "deleted_by"), instant(rs, "deleted_at"),
                rs.getString("delete_reason")
        );
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    private record Filter(String where, MapSqlParameterSource parameters) { }
}
