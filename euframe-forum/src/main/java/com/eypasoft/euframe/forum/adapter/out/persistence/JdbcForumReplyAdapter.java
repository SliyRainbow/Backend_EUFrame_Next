package com.eypasoft.euframe.forum.adapter.out.persistence;

import com.eypasoft.euframe.common.utils.SqlLikePatterns;
import com.eypasoft.euframe.forum.application.port.in.ForumReplyUseCase;
import com.eypasoft.euframe.forum.application.port.out.ForumReplyPersistencePort;
import com.eypasoft.euframe.user.api.AccountStandingSql;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

@Repository
public class JdbcForumReplyAdapter implements ForumReplyPersistencePort {
    /**
     * 楼层照常取出，只多算一列作者账号是否正常（判定归用户模块）：封禁作者的楼层不删不跳号，
     * 内容由应用层换成屏蔽提示。
     */
    private static final String SELECT_COLUMNS = """
            SELECT r.id, r.topic_id, r.author_id, r.parent_reply_id, r.reply_to_user_id,
                   r.floor_no, r.content_html, r.reaction_count, r.highlighted, r.created_at,
                   r.edited_at,
                   %s AS author_in_good_standing
            FROM forum.reply r
            """.formatted(AccountStandingSql.inGoodStanding("r.author_id"));

    /** 刚发出的回复：作者刚通过登录校验，账号一定正常 */
    private static final String INSERT_RETURNING =
            "RETURNING id, topic_id, author_id, parent_reply_id, reply_to_user_id, floor_no, content_html,"
                    + " reaction_count, highlighted, created_at, edited_at,"
                    + " TRUE AS author_in_good_standing";

    private static final RowMapper<ReplyRecord> ROW_MAPPER = JdbcForumReplyAdapter::mapRow;
    private static final RowMapper<AdminReplyRecord> ADMIN_ROW_MAPPER = JdbcForumReplyAdapter::mapAdminRow;

    private static final String ADMIN_PAGE_CTE_PREFIX = """
            WITH page AS (
                SELECT r.id, r.created_at
                FROM forum.reply r
                JOIN forum.topic t ON t.id = r.topic_id AND t.status <> 'DRAFT'
            """;

    private static final String ADMIN_OUTER_SELECT = """
            SELECT r.id, r.topic_id, t.title AS topic_title, b.slug AS board_slug, b.name AS board_name,
                   r.author_id, r.parent_reply_id, r.floor_no,
                   p.floor_no AS parent_floor_no, p.author_id AS parent_author_id,
                   p.content_html AS parent_content_html, p.status AS parent_status,
                   r.reply_to_user_id, r.content_html, r.status, r.reaction_count,
                   CASE
                       WHEN r.parent_reply_id IS NULL THEN (
                           SELECT count(*) FROM forum.reply cr
                           WHERE cr.parent_reply_id = r.id AND cr.status = 'PUBLISHED'
                       )
                       ELSE 0
                   END AS child_count,
                   r.highlighted,
                   (t.accepted_reply_id IS NOT NULL AND t.accepted_reply_id = r.id) AS accepted,
                   r.created_at,
                   audit_del.operator_id AS deleted_by,
                   audit_del.created_at AS deleted_at,
                   audit_del.detail AS delete_reason
            FROM page
            JOIN forum.reply r ON r.id = page.id
            JOIN forum.topic t ON t.id = r.topic_id
            JOIN forum.board b ON b.id = t.board_id
            LEFT JOIN forum.reply p ON p.id = r.parent_reply_id AND p.topic_id = r.topic_id
            LEFT JOIN LATERAL (
                SELECT candidate.operator_id, candidate.detail, candidate.created_at
                FROM (
                    (
                        SELECT me.id, me.operator_id, me.detail, me.created_at, 1 AS prio
                        FROM forum.moderation_event me
                        WHERE me.target_type = 'REPLY'
                          AND me.action = 'DELETE'
                          AND me.target_id = r.id
                        ORDER BY me.id DESC
                        LIMIT 1
                    )
                    UNION ALL
                    (
                        SELECT me.id, me.operator_id, me.detail, me.created_at, 2 AS prio
                        FROM forum.moderation_event me
                        WHERE r.parent_reply_id IS NOT NULL
                          AND me.target_type = 'REPLY'
                          AND me.action = 'DELETE'
                          AND me.target_id = r.parent_reply_id
                        ORDER BY me.id DESC
                        LIMIT 1
                    )
                ) candidate
                ORDER BY candidate.prio ASC, candidate.id DESC
                LIMIT 1
            ) audit_del ON r.status = 'DELETED'
            ORDER BY page.created_at DESC, page.id DESC
            """;

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcForumReplyAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<ReplyRecord> listFloors(long topicId, Long cursorId, int limit,
                                        ForumReplyUseCase.ReplySort sort, Long authorId) {
        return listFloors(topicId, cursorId, limit, sort, authorId, Set.of());
    }

    @Override
    public List<ReplyRecord> listFloors(long topicId, Long cursorId, int limit,
                                        ForumReplyUseCase.ReplySort sort, Long authorId,
                                        Set<Long> excludedAuthorIds) {
        boolean filterBlocked = excludedAuthorIds != null && !excludedAuthorIds.isEmpty();
        StringBuilder sql = new StringBuilder(SELECT_COLUMNS)
                .append(" WHERE r.topic_id = :topicId AND r.parent_reply_id IS NULL AND r.status = 'PUBLISHED'");
        MapSqlParameterSource params = new MapSqlParameterSource(Map.of("topicId", topicId, "limit", limit));
        if (authorId != null) {
            sql.append(" AND r.author_id = :authorId");
            params.addValue("authorId", authorId);
        }
        if (filterBlocked) {
            sql.append(" AND r.author_id NOT IN (:excludedAuthorIds)");
            params.addValue("excludedAuthorIds", excludedAuthorIds);
        }
        if (cursorId != null) {
            // HOT 用 (reaction_count, id) 行值比较做 keyset 翻页，游标依旧只传上一页末条的 id
            sql.append(switch (sort) {
                case OLDEST -> " AND r.id > :cursorId";
                case NEWEST -> " AND r.id < :cursorId";
                case HOT -> """
                         AND (r.reaction_count, r.id) < (
                            SELECT r2.reaction_count, r2.id FROM forum.reply r2 WHERE r2.id = :cursorId
                        )""";
            });
            params.addValue("cursorId", cursorId);
        }
        sql.append(switch (sort) {
            case OLDEST -> " ORDER BY r.id";
            case NEWEST -> " ORDER BY r.id DESC";
            case HOT -> " ORDER BY r.reaction_count DESC, r.id DESC";
        }).append(" LIMIT :limit");
        return jdbc.query(sql.toString(), params, ROW_MAPPER);
    }

    @Override
    public List<ReplyRecord> listChildren(Collection<Long> parentReplyIds, int limitPerParent) {
        return listChildren(parentReplyIds, limitPerParent, Set.of());
    }

    @Override
    public List<ReplyRecord> listChildren(Collection<Long> parentReplyIds, int limitPerParent,
                                          Set<Long> excludedAuthorIds) {
        if (parentReplyIds == null || parentReplyIds.isEmpty()) return List.of();
        boolean filterBlocked = excludedAuthorIds != null && !excludedAuthorIds.isEmpty();
        String blockedClause = filterBlocked ? " AND r.author_id NOT IN (:excludedAuthorIds)" : "";
        if (limitPerParent <= 0) {
            MapSqlParameterSource params = new MapSqlParameterSource("parentIds", parentReplyIds);
            if (filterBlocked) params.addValue("excludedAuthorIds", excludedAuthorIds);
            return jdbc.query(SELECT_COLUMNS + """
                    WHERE r.parent_reply_id IN (:parentIds)
                      AND r.parent_reply_id IS NOT NULL
                      AND r.status = 'PUBLISHED'%s
                    ORDER BY r.id
                    """.formatted(blockedClause), params, ROW_MAPPER);
        }
        // 每个主楼只带前 N 条：一个 200 层的楼中楼不该把整页响应撑爆
        List<Long> uniqueParentIds = parentReplyIds.stream()
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (uniqueParentIds.isEmpty()) return List.of();
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("parentIds", uniqueParentIds)
                .addValue("limit", limitPerParent);
        if (filterBlocked) params.addValue("excludedAuthorIds", excludedAuthorIds);
        return jdbc.query("""
                SELECT c.id, c.topic_id, c.author_id, c.parent_reply_id, c.reply_to_user_id,
                       c.floor_no, c.content_html, c.reaction_count, c.highlighted, c.created_at,
                       c.edited_at,
                       %s AS author_in_good_standing
                  FROM unnest(CAST(ARRAY[:parentIds] AS bigint[])) AS p(parent_id)
                  CROSS JOIN LATERAL (
                       SELECT r.id, r.topic_id, r.author_id, r.parent_reply_id, r.reply_to_user_id,
                              r.floor_no, r.content_html, r.reaction_count, r.highlighted,
                              r.created_at, r.edited_at
                         FROM forum.reply r
                        WHERE r.parent_reply_id = p.parent_id
                          AND r.parent_reply_id IS NOT NULL
                          AND r.status = 'PUBLISHED'%s
                        ORDER BY r.parent_reply_id, r.id
                        LIMIT :limit
                  ) c
                 ORDER BY c.parent_reply_id, c.id
                """.formatted(AccountStandingSql.inGoodStanding("c.author_id"), blockedClause),
                params, ROW_MAPPER);
    }

    @Override
    public Map<Long, Long> countChildren(Collection<Long> parentReplyIds) {
        return countChildren(parentReplyIds, Set.of());
    }

    @Override
    public Map<Long, Long> countChildren(Collection<Long> parentReplyIds, Set<Long> excludedAuthorIds) {
        if (parentReplyIds == null || parentReplyIds.isEmpty()) return Map.of();
        boolean filterBlocked = excludedAuthorIds != null && !excludedAuthorIds.isEmpty();
        String blockedClause = filterBlocked ? " AND author_id NOT IN (:excludedAuthorIds)" : "";
        MapSqlParameterSource params = new MapSqlParameterSource("parentIds", parentReplyIds);
        if (filterBlocked) params.addValue("excludedAuthorIds", excludedAuthorIds);
        Map<Long, Long> counts = new java.util.HashMap<>();
        jdbc.query("""
                SELECT parent_reply_id, count(*) AS total
                  FROM forum.reply
                 WHERE parent_reply_id IN (:parentIds)
                   AND parent_reply_id IS NOT NULL
                   AND status = 'PUBLISHED'%s
                 GROUP BY parent_reply_id
                """.formatted(blockedClause), params,
                rs -> { counts.put(rs.getLong("parent_reply_id"), rs.getLong("total")); });
        return counts;
    }

    @Override
    public List<ReplyRecord> listChildrenPage(long parentReplyId, Long cursorId, int limit) {
        return listChildrenPage(parentReplyId, cursorId, limit, Set.of());
    }

    @Override
    public List<ReplyRecord> listChildrenPage(long parentReplyId, Long cursorId, int limit,
                                              Set<Long> excludedAuthorIds) {
        boolean filterBlocked = excludedAuthorIds != null && !excludedAuthorIds.isEmpty();
        StringBuilder sql = new StringBuilder(SELECT_COLUMNS)
                .append(" WHERE r.parent_reply_id = :parentId")
                .append(" AND r.parent_reply_id IS NOT NULL")
                .append(" AND r.status = 'PUBLISHED'");
        MapSqlParameterSource params = new MapSqlParameterSource("parentId", parentReplyId)
                .addValue("limit", limit);
        if (filterBlocked) {
            sql.append(" AND r.author_id NOT IN (:excludedAuthorIds)");
            params.addValue("excludedAuthorIds", excludedAuthorIds);
        }
        if (cursorId != null) {
            sql.append(" AND r.id > :cursorId");
            params.addValue("cursorId", cursorId);
        }
        sql.append(" ORDER BY r.parent_reply_id, r.id LIMIT :limit");
        return jdbc.query(sql.toString(), params, ROW_MAPPER);
    }

    @Override
    public List<ReplyRecord> listHighlighted(long topicId, int limit) {
        return listHighlighted(topicId, limit, Set.of());
    }

    @Override
    public List<ReplyRecord> listHighlighted(long topicId, int limit, Set<Long> excludedAuthorIds) {
        boolean filterBlocked = excludedAuthorIds != null && !excludedAuthorIds.isEmpty();
        String blockedClause = filterBlocked ? " AND r.author_id NOT IN (:excludedAuthorIds)" : "";
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("topicId", topicId)
                .addValue("limit", limit);
        if (filterBlocked) params.addValue("excludedAuthorIds", excludedAuthorIds);
        return jdbc.query(SELECT_COLUMNS + """
                WHERE r.topic_id = :topicId AND r.highlighted AND r.status = 'PUBLISHED'%s
                ORDER BY COALESCE(r.floor_no, 0), r.id
                LIMIT :limit
                """.formatted(blockedClause), params, ROW_MAPPER);
    }

    @Override
    public boolean setHighlighted(long replyId, boolean highlighted) {
        return jdbc.update("""
                UPDATE forum.reply SET highlighted = :highlighted
                 WHERE id = :id AND status = 'PUBLISHED' AND highlighted <> :highlighted
                """, Map.of("id", replyId, "highlighted", highlighted)) > 0;
    }

    @Override
    public Optional<ReplyRecord> findPublishedById(long replyId) {
        return jdbc.query(SELECT_COLUMNS + " WHERE id = :id AND status = 'PUBLISHED'",
                        Map.of("id", replyId), ROW_MAPPER)
                .stream().findFirst();
    }

    @Override
    public Optional<ReplyRecord> findAnyById(long replyId) {
        return jdbc.query(SELECT_COLUMNS + " WHERE id = :id", Map.of("id", replyId), ROW_MAPPER)
                .stream().findFirst();
    }

    @Override
    @Transactional
    public Optional<Integer> softDeleteWithChildren(long replyId) {
        // Insertions lock the topic before adding a reply. Use the same order so the
        // remaining-reply projection cannot race with a concurrent insertion.
        var topicIds = jdbc.queryForList("""
                SELECT t.id FROM forum.topic t JOIN forum.reply r ON r.topic_id = t.id
                WHERE r.id = :id AND r.status = 'PUBLISHED' FOR UPDATE OF t
                """, Map.of("id", replyId), Long.class);
        if (topicIds.isEmpty()) return Optional.empty();
        return jdbc.query("""
                        WITH target AS (
                            SELECT id, topic_id FROM forum.reply
                            WHERE id = :id AND status = 'PUBLISHED'
                            FOR UPDATE
                        ), removed AS (
                            UPDATE forum.reply r
                            SET status = 'DELETED', updated_at = CURRENT_TIMESTAMP
                            FROM target
                            WHERE r.status = 'PUBLISHED'
                              AND (r.id = target.id OR r.parent_reply_id = target.id)
                            RETURNING r.id
                        ), total AS (
                            SELECT count(*) AS n FROM removed
                        ), latest AS (
                            SELECT r.author_id, r.created_at FROM forum.reply r
                            WHERE r.topic_id = :topicId AND r.status = 'PUBLISHED'
                              AND NOT EXISTS (SELECT 1 FROM removed d WHERE d.id = r.id)
                            ORDER BY r.created_at DESC, r.id DESC LIMIT 1
                        ), topic_touch AS (
                            UPDATE forum.topic t
                            SET reply_count = GREATEST(0, t.reply_count - total.n),
                                last_reply_user_id = (SELECT author_id FROM latest),
                                last_reply_at = COALESCE((SELECT created_at FROM latest), t.published_at, t.created_at),
                                updated_at = CURRENT_TIMESTAMP
                            FROM target, total
                            WHERE t.id = target.topic_id
                            RETURNING t.board_id
                        ), board_touch AS (
                            UPDATE forum.board b
                            SET reply_count = GREATEST(0, b.reply_count - total.n),
                                updated_at = CURRENT_TIMESTAMP
                            FROM topic_touch, total
                            WHERE b.id = topic_touch.board_id
                        )
                        SELECT n FROM total
                        """, Map.of("id", replyId, "topicId", topicIds.getFirst()),
                        (rs, i) -> rs.getInt(1))
                .stream().filter(count -> count > 0).findFirst();
    }

    @Override
    public boolean hasUserReplied(long topicId, long userId) {
        Boolean replied = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM forum.reply
                    WHERE topic_id = :topicId AND author_id = :userId AND status = 'PUBLISHED'
                )
                """, Map.of("topicId", topicId, "userId", userId), Boolean.class);
        return Boolean.TRUE.equals(replied);
    }

    @Override
    public Set<Long> findReactedReplyIds(long userId, Collection<Long> replyIds) {
        if (replyIds == null || replyIds.isEmpty()) return Set.of();
        return new HashSet<>(jdbc.queryForList("""
                SELECT reply_id FROM forum.reply_reaction
                WHERE user_id = :userId AND reply_id IN (:replyIds)
                """, Map.of("userId", userId, "replyIds", replyIds), Long.class));
    }

    @Override
    public boolean hasReplyReaction(long replyId, long userId) {
        Boolean liked = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM forum.reply_reaction WHERE reply_id = :replyId AND user_id = :userId
                )
                """, Map.of("replyId", replyId, "userId", userId), Boolean.class);
        return Boolean.TRUE.equals(liked);
    }

    @Override
    @Transactional
    public Optional<Long> addReplyReaction(long replyId, long userId) {
        return jdbc.query("""
                        WITH target AS (
                            SELECT id FROM forum.reply WHERE id = :replyId AND status = 'PUBLISHED'
                        ), inserted AS (
                            INSERT INTO forum.reply_reaction (reply_id, user_id)
                            SELECT id, :userId FROM target
                            ON CONFLICT (reply_id, user_id) DO NOTHING
                            RETURNING 1
                        )
                        UPDATE forum.reply r
                        SET reaction_count = r.reaction_count + (SELECT count(*) FROM inserted),
                            updated_at = CURRENT_TIMESTAMP
                        FROM target
                        WHERE r.id = target.id
                        RETURNING r.reaction_count
                        """, Map.of("replyId", replyId, "userId", userId),
                        (rs, i) -> rs.getLong(1))
                .stream().findFirst();
    }

    @Override
    @Transactional
    public Optional<Long> removeReplyReaction(long replyId, long userId) {
        return jdbc.query("""
                        WITH target AS (
                            SELECT id FROM forum.reply WHERE id = :replyId AND status = 'PUBLISHED'
                        ), deleted AS (
                            DELETE FROM forum.reply_reaction rr
                            USING target
                            WHERE rr.reply_id = target.id AND rr.user_id = :userId
                            RETURNING 1
                        )
                        UPDATE forum.reply r
                        SET reaction_count = GREATEST(0, r.reaction_count - (SELECT count(*) FROM deleted)),
                            updated_at = CURRENT_TIMESTAMP
                        FROM target
                        WHERE r.id = target.id
                        RETURNING r.reaction_count
                        """, Map.of("replyId", replyId, "userId", userId),
                        (rs, i) -> rs.getLong(1))
                .stream().findFirst();
    }

    @Override
    @Transactional
    public Optional<ReplyRecord> insertFloor(long topicId, long authorId, String contentHtml) {
        return jdbc.query("""
                        WITH bumped AS (
                            UPDATE forum.topic
                            SET floor_counter = floor_counter + 1,
                                reply_count = reply_count + 1,
                                last_reply_at = CURRENT_TIMESTAMP,
                                last_reply_user_id = :authorId,
                                updated_at = CURRENT_TIMESTAMP
                            WHERE id = :topicId AND status = 'PUBLISHED' AND NOT locked
                            RETURNING id, board_id, floor_counter
                        ), board_touch AS (
                            UPDATE forum.board b
                            SET reply_count = b.reply_count + 1,
                                last_active_at = CURRENT_TIMESTAMP,
                                updated_at = CURRENT_TIMESTAMP
                            FROM bumped
                            WHERE b.id = bumped.board_id
                        )
                        INSERT INTO forum.reply (topic_id, author_id, floor_no, content_html)
                        SELECT bumped.id, :authorId, bumped.floor_counter, :contentHtml FROM bumped
                        """ + INSERT_RETURNING,
                        Map.of("topicId", topicId, "authorId", authorId, "contentHtml", contentHtml),
                        ROW_MAPPER)
                .stream().findFirst();
    }

    @Override
    @Transactional
    public Optional<ReplyRecord> insertChild(long topicId, long parentReplyId, long authorId,
                                             Long replyToUserId, String contentHtml) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("topicId", topicId)
                .addValue("parentReplyId", parentReplyId)
                .addValue("authorId", authorId)
                .addValue("replyToUserId", replyToUserId)
                .addValue("contentHtml", contentHtml);
        return jdbc.query("""
                        WITH bumped AS (
                            UPDATE forum.topic
                            SET reply_count = reply_count + 1,
                                last_reply_at = CURRENT_TIMESTAMP,
                                last_reply_user_id = :authorId,
                                updated_at = CURRENT_TIMESTAMP
                            WHERE id = :topicId AND status = 'PUBLISHED' AND NOT locked
                            RETURNING id, board_id
                        ), board_touch AS (
                            UPDATE forum.board b
                            SET reply_count = b.reply_count + 1,
                                last_active_at = CURRENT_TIMESTAMP,
                                updated_at = CURRENT_TIMESTAMP
                            FROM bumped
                            WHERE b.id = bumped.board_id
                        )
                        INSERT INTO forum.reply (topic_id, author_id, parent_reply_id, reply_to_user_id, content_html)
                        SELECT bumped.id, :authorId, :parentReplyId, :replyToUserId, :contentHtml FROM bumped
                        """ + INSERT_RETURNING,
                        params, ROW_MAPPER)
                .stream().findFirst();
    }

    @Override
    @Transactional
    public Optional<ReplyRecord> updateContent(long topicId, long replyId, String contentHtml) {
        return jdbc.query("""
                        UPDATE forum.reply r
                        SET content_html = :contentHtml,
                            edited_at = CURRENT_TIMESTAMP,
                            updated_at = CURRENT_TIMESTAMP
                        WHERE r.id = :replyId AND r.topic_id = :topicId AND r.status = 'PUBLISHED'
                        RETURNING r.id, r.topic_id, r.author_id, r.parent_reply_id, r.reply_to_user_id,
                                  r.floor_no, r.content_html, r.reaction_count, r.highlighted,
                                  r.created_at, r.edited_at,
                                  %s AS author_in_good_standing
                        """.formatted(AccountStandingSql.inGoodStanding("r.author_id")),
                        Map.of("topicId", topicId, "replyId", replyId, "contentHtml", contentHtml),
                        ROW_MAPPER)
                .stream().findFirst();
    }

    private static ReplyRecord mapRow(ResultSet rs, int rowNum) throws SQLException {
        long parentReplyId = rs.getLong("parent_reply_id");
        boolean hasParent = !rs.wasNull();
        long replyToUserId = rs.getLong("reply_to_user_id");
        boolean hasReplyTo = !rs.wasNull();
        int floorNo = rs.getInt("floor_no");
        boolean hasFloor = !rs.wasNull();
        return new ReplyRecord(
                rs.getLong("id"),
                rs.getLong("topic_id"),
                rs.getLong("author_id"),
                hasParent ? parentReplyId : null,
                hasReplyTo ? replyToUserId : null,
                hasFloor ? floorNo : null,
                rs.getString("content_html"),
                rs.getLong("reaction_count"),
                rs.getBoolean("highlighted"),
                JdbcForumBoardAdapter.instant(rs, "created_at"),
                rs.getBoolean("author_in_good_standing"),
                JdbcForumBoardAdapter.instant(rs, "edited_at")
        );
    }

    @Override
    public List<AdminReplyRecord> pageForAdmin(String status, Long topicId, Long authorId, String keyword,
                                               int offset, int limit) {
        StringBuilder sql = new StringBuilder(ADMIN_PAGE_CTE_PREFIX);
        MapSqlParameterSource params = adminReplyFilters(sql, status, topicId, authorId, keyword);
        sql.append(" ORDER BY r.created_at DESC, r.id DESC LIMIT :limit OFFSET :offset\n)\n")
                .append(ADMIN_OUTER_SELECT);
        params.addValue("limit", limit).addValue("offset", offset);
        return jdbc.query(sql.toString(), params, ADMIN_ROW_MAPPER);
    }

    @Override
    public long countForAdmin(String status, Long topicId, Long authorId, String keyword) {
        StringBuilder sql = new StringBuilder(
                "SELECT count(*) FROM forum.reply r JOIN forum.topic t ON t.id = r.topic_id AND t.status <> 'DRAFT'");
        MapSqlParameterSource params = adminReplyFilters(sql, status, topicId, authorId, keyword);
        Long count = jdbc.queryForObject(sql.toString(), params, Long.class);
        return count == null ? 0L : count;
    }

    private static MapSqlParameterSource adminReplyFilters(
            StringBuilder sql, String status, Long topicId, Long authorId, String keyword) {
        MapSqlParameterSource params = new MapSqlParameterSource("status", status);
        sql.append(" WHERE r.status = :status");
        if (topicId != null) {
            sql.append(" AND r.topic_id = :topicId");
            params.addValue("topicId", topicId);
        }
        if (authorId != null) {
            sql.append(" AND r.author_id = :authorId");
            params.addValue("authorId", authorId);
        }
        if (keyword != null && !keyword.isBlank()) {
            sql.append(" AND (r.content_html ILIKE :keyword ESCAPE '\\' OR t.title ILIKE :keyword ESCAPE '\\')");
            params.addValue("keyword", "%" + SqlLikePatterns.escape(keyword) + "%");
        }
        return params;
    }

    private static AdminReplyRecord mapAdminRow(ResultSet rs, int rowNum) throws SQLException {
        long parentReplyId = rs.getLong("parent_reply_id");
        boolean hasParent = !rs.wasNull();
        int floorNo = rs.getInt("floor_no");
        boolean hasFloor = !rs.wasNull();
        int parentFloorNo = rs.getInt("parent_floor_no");
        boolean hasParentFloor = !rs.wasNull();
        long parentAuthorId = rs.getLong("parent_author_id");
        boolean hasParentAuthor = !rs.wasNull();
        long replyToUserId = rs.getLong("reply_to_user_id");
        boolean hasReplyTo = !rs.wasNull();
        long deletedBy = rs.getLong("deleted_by");
        boolean hasDeletedBy = !rs.wasNull();
        Instant deletedAt = JdbcForumBoardAdapter.instant(rs, "deleted_at");
        String deleteReason = rs.getString("delete_reason");
        return new AdminReplyRecord(
                rs.getLong("id"),
                rs.getLong("topic_id"),
                rs.getString("topic_title"),
                rs.getString("board_slug"),
                rs.getString("board_name"),
                rs.getLong("author_id"),
                hasParent ? parentReplyId : null,
                hasFloor ? floorNo : null,
                hasParentFloor ? parentFloorNo : null,
                hasParentAuthor ? parentAuthorId : null,
                rs.getString("parent_content_html"),
                rs.getString("parent_status"),
                hasReplyTo ? replyToUserId : null,
                rs.getString("content_html"),
                rs.getString("status"),
                rs.getLong("reaction_count"),
                rs.getLong("child_count"),
                rs.getBoolean("highlighted"),
                rs.getBoolean("accepted"),
                JdbcForumBoardAdapter.instant(rs, "created_at"),
                hasDeletedBy ? deletedBy : null,
                deletedAt,
                deleteReason == null || deleteReason.isBlank() ? null : deleteReason
        );
    }
}
