package com.eypasoft.euframe.engagement.interaction.adapter.out.persistence;

import com.eypasoft.euframe.common.exception.BusinessException;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.util.Map;

/** 线程写入统一先锁主评论，再读取或修改回复。调用方必须持有写事务。 */
final class CommentThreadLocks {
    private CommentThreadLocks() { }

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
}
