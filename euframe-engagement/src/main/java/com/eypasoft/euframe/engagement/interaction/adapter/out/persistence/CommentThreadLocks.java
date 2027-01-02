package com.eypasoft.euframe.engagement.interaction.adapter.out.persistence;

import com.eypasoft.euframe.common.exception.BusinessException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.Map;

/** 线程写入统一先锁主评论，再读取或修改回复。调用方必须持有写事务。 */
final class CommentThreadLocks {
    private CommentThreadLocks() { }

    record SoftDeleteResult(int deleted, int visible) { }

    static void lockRootOf(NamedParameterJdbcTemplate jdbc, long commentId) {
        jdbc.query("""
                SELECT root.id FROM interaction.comment root
                WHERE root.id = (SELECT COALESCE(parent_id, id) FROM interaction.comment WHERE id = :id)
                FOR UPDATE OF root
                """, Map.of("id", commentId), (rs, row) -> rs.getLong("id"));
    }

    static void requireVisibleRoot(NamedParameterJdbcTemplate jdbc, long articleId, long rootId) {
        var roots = jdbc.query("""
                SELECT id FROM interaction.comment
                WHERE id = :rootId AND article_id = :articleId AND parent_id IS NULL AND status = 'VISIBLE'
                FOR UPDATE
                """, Map.of("rootId", rootId, "articleId", articleId), (rs, row) -> rs.getLong("id"));
        if (roots.isEmpty()) throw new BusinessException(409, "所属主评论已不可见，请刷新后重试");
    }

    /** 锁定主评论后软删除目标评论及其子回复，并按本次删除的可见评论数递减作品评论计数。 */
    static SoftDeleteResult softDeleteThread(
            NamedParameterJdbcTemplate jdbc,
            Long articleId,
            long commentId,
            long actorId,
            String reason,
            boolean clearPinned
    ) {
        lockRootOf(jdbc, commentId);
        String articleFilter = articleId == null ? "" : "c.article_id = :articleId AND ";
        String pinClear = clearPinned ? "pinned = false, pinned_at = NULL, " : "";
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("commentId", commentId)
                .addValue("actorId", actorId)
                .addValue("reason", reason);
        if (articleId != null) {
            params.addValue("articleId", articleId);
        }
        String sql = """
                WITH doomed AS (
                    SELECT c.id, c.article_id, c.status
                    FROM interaction.comment c
                    WHERE %s(c.id = :commentId OR c.parent_id = :commentId) AND c.status <> 'DELETED'
                    FOR UPDATE
                ), removed AS (
                    UPDATE interaction.comment c
                    SET status = 'DELETED', %sdeleted_by = :actorId, deleted_at = CURRENT_TIMESTAMP,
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
                """.formatted(articleFilter, pinClear);
        SoftDeleteResult result = jdbc.queryForObject(
                sql, params, (rs, rowNumber) -> new SoftDeleteResult(rs.getInt("deleted"), rs.getInt("visible")));
        return result == null ? new SoftDeleteResult(0, 0) : result;
    }
}
