package com.eypasoft.euframe.engagement.interaction.adapter.out.persistence;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.utils.JdbcValues;
import com.eypasoft.euframe.common.utils.SqlLikePatterns;
import com.eypasoft.euframe.engagement.api.ModerateCommentsUseCase;
import com.eypasoft.euframe.engagement.interaction.application.port.out.CommentModerationPort;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public class JdbcCommentModerationAdapter implements CommentModerationPort {

    private static final String SELECT = """
            SELECT c.id, c.article_id, a.title AS article_title, a.article_type, c.user_id,
                   c.guest_author_name, c.parent_id, c.reply_to_user_id, c.guest_reply_to_name,
                   p.user_id AS parent_user_id, p.guest_author_name AS parent_guest_author_name,
                   left(p.content_text, 160) AS parent_excerpt, p.status AS parent_status,
                   (SELECT count(*) FROM interaction.comment r
                    WHERE r.parent_id = c.id AND r.status = 'VISIBLE') AS reply_count,
                   c.content_text, c.status, c.like_count, c.created_at, c.deleted_by, c.deleted_at, c.delete_reason
            FROM interaction.comment c
            JOIN content.article a ON a.id = c.article_id AND a.deleted_at IS NULL
            LEFT JOIN interaction.comment p ON p.id = c.parent_id
            """;

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcCommentModerationAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<CommentRow> find(ModerateCommentsUseCase.Query query, long offset, int limit) {
        Filter filter = filter(query);
        String sql = """
                WITH page AS MATERIALIZED (
                    SELECT c.id, c.created_at
                    FROM interaction.comment c
                    JOIN content.article a ON a.id = c.article_id AND a.deleted_at IS NULL
                """ + filter.where() + """
                     ORDER BY c.created_at DESC, c.id DESC
                    LIMIT :limit OFFSET :offset
                )
                SELECT c.id, c.article_id, a.title AS article_title, a.article_type, c.user_id,
                       c.guest_author_name, c.parent_id, c.reply_to_user_id, c.guest_reply_to_name,
                       p.user_id AS parent_user_id, p.guest_author_name AS parent_guest_author_name,
                       left(p.content_text, 160) AS parent_excerpt, p.status AS parent_status,
                       COALESCE(rc.reply_count, 0) AS reply_count,
                       c.content_text, c.status, c.like_count, c.created_at, c.deleted_by, c.deleted_at, c.delete_reason
                FROM page
                JOIN interaction.comment c ON c.id = page.id
                JOIN content.article a ON a.id = c.article_id AND a.deleted_at IS NULL
                LEFT JOIN interaction.comment p ON p.id = c.parent_id
                LEFT JOIN (
                    SELECT r.parent_id, count(*) AS reply_count
                    FROM interaction.comment r
                    WHERE r.parent_id IN (SELECT id FROM page)
                      AND r.status = 'VISIBLE'
                    GROUP BY r.parent_id
                ) rc ON rc.parent_id = c.id
                ORDER BY page.created_at DESC, page.id DESC
                """;
        return jdbc.query(sql, filter.parameters().addValue("limit", limit).addValue("offset", offset), this::row);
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

    @Override
    @Transactional
    public ApprovedComment approvePending(long commentId) {
        CommentThreadLocks.lockRootOf(jdbc, commentId);
        record LockedTarget(
                long id, long articleId, long articleAuthorId, String articleTitle, String articleType,
                long userId, Long parentId, Long replyToUserId, String guestReplyToName,
                String status, String contentText, List<Long> mentionIds
        ) { }
        LockedTarget locked = jdbc.query("""
                SELECT c.id, c.article_id, a.author_id AS article_author_id, a.title AS article_title, a.article_type,
                       c.user_id, c.parent_id, c.reply_to_user_id, c.guest_reply_to_name,
                       c.status, c.content_text, c.mention_user_ids
                FROM interaction.comment c
                JOIN content.article a ON a.id = c.article_id AND a.deleted_at IS NULL
                WHERE c.id = :commentId
                FOR UPDATE OF c
                """, Map.of("commentId", commentId), (rs, rowNum) -> new LockedTarget(
                rs.getLong("id"),
                rs.getLong("article_id"),
                rs.getLong("article_author_id"),
                rs.getString("article_title"),
                rs.getString("article_type"),
                rs.getLong("user_id"),
                JdbcValues.nullableLong(rs, "parent_id"),
                JdbcValues.nullableLong(rs, "reply_to_user_id"),
                rs.getString("guest_reply_to_name"),
                rs.getString("status"),
                rs.getString("content_text"),
                mentionIds(rs)
        )).stream().findFirst().orElseThrow(() ->
                new BusinessException(404, "评论不存在或所属作品已删除"));

        if (!"PENDING".equals(locked.status())) {
            throw new BusinessException(409, "该评论已处理，请刷新列表");
        }
        Long parentUserId = null;
        if (locked.parentId() != null) {
            record ParentRow(String status, long userId, String guestAuthorName) { }
            ParentRow parent = jdbc.query(
                    "SELECT status, user_id, guest_author_name FROM interaction.comment WHERE id = :parentId",
                    Map.of("parentId", locked.parentId()),
                    (rs, rowNum) -> new ParentRow(rs.getString("status"), rs.getLong("user_id"), rs.getString("guest_author_name"))
            ).stream().findFirst().orElse(null);
            String parentStatus = parent == null ? null : parent.status();
            if ("PENDING".equals(parentStatus)) {
                throw new BusinessException(409, "请先审核通过所属主楼评论");
            }
            if (!"VISIBLE".equals(parentStatus)) {
                throw new BusinessException(409, "所属主楼评论已不可见，无法通过该回复");
            }
            if (parent.guestAuthorName() == null || parent.guestAuthorName().isBlank()) {
                parentUserId = parent.userId();
            }
        }

        int updated = jdbc.update("""
                UPDATE interaction.comment
                SET status = 'VISIBLE', updated_at = CURRENT_TIMESTAMP, version = version + 1
                WHERE id = :commentId AND status = 'PENDING'
                """, Map.of("commentId", commentId));
        if (updated != 1) {
            throw new BusinessException(409, "该评论已处理，请刷新列表");
        }
        jdbc.update("""
                INSERT INTO content.article_stat (article_id, comment_count)
                VALUES (:articleId, 1)
                ON CONFLICT (article_id) DO UPDATE
                SET comment_count = content.article_stat.comment_count + 1,
                    updated_at = CURRENT_TIMESTAMP
                """, Map.of("articleId", locked.articleId()));
        boolean legacyGuestTarget = locked.guestReplyToName() != null && !locked.guestReplyToName().isBlank();
        return new ApprovedComment(
                locked.id(), locked.articleId(), locked.articleAuthorId(), locked.articleTitle(), locked.articleType(),
                locked.userId(), parentUserId, locked.replyToUserId(), legacyGuestTarget,
                locked.contentText(), locked.mentionIds()
        );
    }

    /** 锁定主评论后使用新的语句快照删除线程，计数仅递减本次删除的可见评论。 */
    @Override
    @Transactional
    public DeletedThread deleteThread(long commentId, long moderatorId, String reason) {
        CommentThreadLocks.lockRootOf(jdbc, commentId);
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
            parameters.addValue("keyword", "%" + SqlLikePatterns.escape(query.keyword()) + "%");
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

    private CommentRow row(ResultSet rs, int rowNumber) throws SQLException {
        Long parentId = JdbcValues.nullableLong(rs, "parent_id");
        String rawParentStatus = rs.getString("parent_status");
        ReplyTarget replyTarget = parentId == null ? null : new ReplyTarget(
                JdbcValues.nullableLong(rs, "reply_to_user_id"),
                rs.getString("guest_reply_to_name"),
                JdbcValues.nullableLong(rs, "parent_user_id"),
                rs.getString("parent_guest_author_name"),
                rs.getString("parent_excerpt"),
                rawParentStatus == null ? null : ModerateCommentsUseCase.Status.valueOf(rawParentStatus)
        );
        return new CommentRow(
                rs.getLong("id"), rs.getLong("article_id"), rs.getString("article_title"), rs.getString("article_type"),
                rs.getLong("user_id"), rs.getString("guest_author_name"), parentId, replyTarget,
                rs.getInt("reply_count"), rs.getString("content_text"),
                ModerateCommentsUseCase.Status.valueOf(rs.getString("status")), rs.getLong("like_count"),
                JdbcValues.offsetInstant(rs, "created_at"), JdbcValues.nullableLong(rs, "deleted_by"),
                JdbcValues.offsetInstant(rs, "deleted_at"),
                rs.getString("delete_reason")
        );
    }

    private static List<Long> mentionIds(ResultSet rs) throws SQLException {
        java.sql.Array array = rs.getArray("mention_user_ids");
        if (array == null) return List.of();
        try {
            Object raw = array.getArray();
            if (!(raw instanceof Long[] values)) return List.of();
            return java.util.Arrays.stream(values).filter(java.util.Objects::nonNull).toList();
        } finally {
            array.free();
        }
    }

    private record Filter(String where, MapSqlParameterSource parameters) { }
}
