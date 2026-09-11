package com.eypasoft.euframe.forum.adapter.out.persistence;

import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public class JdbcForumTopicAdapter implements ForumTopicPersistencePort {
    /** 流查询只取正文前 500 字符供摘要，避免整页大字段搬运。 */
    private static final String SUMMARY_SELECT = """
            SELECT t.id, t.board_id, b.slug AS board_slug, b.name AS board_name,
                   t.author_id, t.type, t.accepted_reply_id, t.title,
                   LEFT(t.content_html, 500) AS content_html, t.cover_image,
                   t.status, t.view_access, t.locked, t.pinned_scope, t.featured,
                   t.view_count, t.reply_count, t.favorite_count, t.score_total, t.hot_score,
                   b.view_access AS board_view_access,
                   t.last_reply_at, t.created_at
            FROM forum.topic t
            JOIN forum.board b ON b.id = t.board_id
            """;

    private static final String DETAIL_SELECT = SUMMARY_SELECT
            .replace("LEFT(t.content_html, 500) AS content_html", "t.content_html");

    private static final RowMapper<TopicRecord> ROW_MAPPER = JdbcForumTopicAdapter::mapRow;

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcForumTopicAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<TopicRecord> listPinned(Long boardId, StreamFilter filter, Long viewerId, boolean viewerVip) {
        if (isViewerScoped(filter) && viewerId == null) return List.of();
        String scopeCondition = boardId == null
                ? "t.pinned_scope = 'GLOBAL'"
                : "(t.pinned_scope = 'GLOBAL' OR (t.pinned_scope = 'BOARD' AND t.board_id = :boardId))";
        MapSqlParameterSource params = new MapSqlParameterSource("boardId", boardId)
                .addValue("viewerId", viewerId)
                .addValue("viewerVip", viewerVip);
        // 置顶区同样受栏目筛选约束：在「精华」栏目里不该冒出非精华的置顶帖
        return jdbc.query(SUMMARY_SELECT + """
                        WHERE t.status = 'PUBLISHED' AND %s%s%s
                        ORDER BY CASE t.pinned_scope WHEN 'GLOBAL' THEN 0 ELSE 1 END, t.last_reply_at DESC
                        LIMIT 10
                        """.formatted(scopeCondition, filterClause(filter), BOARD_ACCESS_CLAUSE),
                params, ROW_MAPPER);
    }

    /**
     * 版块级阅读权限过滤：受限版块的帖子不该出现在没资格的人的列表里。
     * 帖子级 view_access 是"列出来、正文上锁"，版块级是"根本不列出来"——
     * 老站 plate 的 allow_view 就是后者的语义。
     */
    // 前导换行必须显式写：文本块会剥掉整块的公共缩进，靠首行空格拼接会拼出 `TRUEAND`
    private static final String BOARD_ACCESS_CLAUSE = "\n" + """
            AND (b.view_access = 'PUBLIC'
                 OR (b.view_access = 'SIGNIN' AND CAST(:viewerId AS bigint) IS NOT NULL)
                 OR (b.view_access = 'VIP' AND :viewerVip))""";

    /** 需要 viewer 才有意义的筛选；未登录时应返回空而不是退化成全站流。 */
    private static boolean isViewerScoped(StreamFilter filter) {
        return filter == StreamFilter.FOLLOWING;
    }

    /**
     * 栏目筛选谓词。已解决用 accepted_reply_id 判定（与采纳动作同一事实），
     * 投票用 EXISTS 子查询（forum.poll 一帖最多一份，行数极少）。
     */
    private static String filterClause(StreamFilter filter) {
        return switch (filter) {
            case ALL -> "";
            case FEATURED -> " AND t.featured = TRUE";
            case QUESTION -> " AND t.type = 'QUESTION'";
            case SOLVED -> " AND t.type = 'QUESTION' AND t.accepted_reply_id IS NOT NULL";
            case POLL -> " AND EXISTS (SELECT 1 FROM forum.poll p WHERE p.topic_id = t.id)";
            case FOLLOWING -> " AND EXISTS (SELECT 1 FROM forum.board_follow f"
                    + " WHERE f.board_id = t.board_id AND f.user_id = :viewerId)";
        };
    }

    /** 热度排序读的是预计算列（见 syncAllHotScores），不在查询里现算。 */
    private static final String HOT_SCORE = "t.hot_score";

    @Override
    public List<TopicRecord> listStream(Long boardId, StreamSort sort, StreamFilter filter, Long viewerId,
                                        boolean viewerVip, StreamCursor cursor, int limit) {
        if (isViewerScoped(filter) && viewerId == null) return List.of();
        String sortExpr = switch (sort) {
            case NEWEST -> "t.created_at";
            case HOT -> HOT_SCORE;
            case SCORE -> "t.score_total";
            case LATEST_REPLY -> "t.last_reply_at";
        };
        StringBuilder sql = new StringBuilder(SUMMARY_SELECT).append(" WHERE t.status = 'PUBLISHED'");
        MapSqlParameterSource params = new MapSqlParameterSource("limit", limit)
                .addValue("viewerId", viewerId)
                .addValue("viewerVip", viewerVip);

        if (boardId == null) {
            // 全站流只把全局置顶挪去置顶区；版块置顶帖仍按时间线出现
            sql.append(" AND t.pinned_scope <> 'GLOBAL'");
        } else {
            sql.append(" AND t.board_id = :boardId AND t.pinned_scope = 'NONE'");
            params.addValue("boardId", boardId);
        }
        sql.append(filterClause(filter)).append(BOARD_ACCESS_CLAUSE);
        if (cursor != null) {
            sql.append(" AND (").append(sortExpr).append(", t.id) < (:cursorKey, :cursorId)");
            params.addValue("cursorKey", sort == StreamSort.HOT || sort == StreamSort.SCORE
                    ? cursor.score()
                    : java.sql.Timestamp.from(cursor.at()));
            params.addValue("cursorId", cursor.id());
        }
        sql.append(" ORDER BY ").append(sortExpr).append(" DESC, t.id DESC LIMIT :limit");
        return jdbc.query(sql.toString(), params, ROW_MAPPER);
    }

    @Override
    public Optional<TopicRecord> findById(long topicId) {
        return jdbc.query(DETAIL_SELECT + " WHERE t.id = :id", Map.of("id", topicId), ROW_MAPPER)
                .stream().findFirst();
    }

    @Override
    public List<TopicRecord> listRelated(long boardId, long excludeId, int limit) {
        return jdbc.query(SUMMARY_SELECT + """
                WHERE t.status = 'PUBLISHED' AND t.board_id = :boardId AND t.id <> :excludeId
                ORDER BY t.last_reply_at DESC, t.id DESC
                LIMIT :limit
                """, Map.of("boardId", boardId, "excludeId", excludeId, "limit", limit), ROW_MAPPER);
    }

    @Override
    @Transactional
    public long insertTopic(NewTopic topic) {
        Long id = jdbc.queryForObject("""
                WITH created AS (
                    INSERT INTO forum.topic (board_id, author_id, type, title, content_html, cover_image, status, view_access)
                    VALUES (:boardId, :authorId, :type, :title, :contentHtml, :coverImage, :status, :viewAccess)
                    RETURNING id, board_id, status
                ), board_touch AS (
                    UPDATE forum.board b
                    SET topic_count = b.topic_count + 1,
                        last_topic_id = created.id,
                        last_active_at = CURRENT_TIMESTAMP,
                        updated_at = CURRENT_TIMESTAMP
                    FROM created
                    WHERE b.id = created.board_id AND created.status = 'PUBLISHED'
                )
                SELECT id FROM created
                """, new MapSqlParameterSource()
                .addValue("boardId", topic.boardId())
                .addValue("authorId", topic.authorId())
                .addValue("type", topic.type())
                .addValue("title", topic.title())
                .addValue("contentHtml", topic.contentHtml())
                .addValue("coverImage", topic.coverImage())
                .addValue("status", topic.status())
                .addValue("viewAccess", topic.viewAccess()), Long.class);
        return id == null ? 0 : id;
    }

    @Override
    public List<TopicRecord> listByAuthor(long authorId, java.util.Collection<String> statuses,
                                          StreamCursor cursor, int limit) {
        StringBuilder sql = new StringBuilder(SUMMARY_SELECT)
                .append(" WHERE t.author_id = :authorId AND t.status IN (:statuses)");
        MapSqlParameterSource params = new MapSqlParameterSource("limit", limit)
                .addValue("authorId", authorId)
                .addValue("statuses", statuses);
        if (cursor != null) {
            sql.append(" AND (t.created_at, t.id) < (:cursorAt, :cursorId)");
            params.addValue("cursorAt", java.sql.Timestamp.from(cursor.at()));
            params.addValue("cursorId", cursor.id());
        }
        sql.append(" ORDER BY t.created_at DESC, t.id DESC LIMIT :limit");
        return jdbc.query(sql.toString(), params, ROW_MAPPER);
    }

    @Override
    public List<FavoriteRecord> listFavorites(long userId, StreamCursor cursor, int limit) {
        StringBuilder sql = new StringBuilder(SUMMARY_SELECT
                .replace("FROM forum.topic t", "FROM forum.topic_favorite f JOIN forum.topic t ON t.id = f.topic_id")
                .replace("t.created_at", "t.created_at, f.created_at AS favorited_at"))
                .append(" WHERE f.user_id = :userId AND t.status = 'PUBLISHED'");
        MapSqlParameterSource params = new MapSqlParameterSource("limit", limit)
                .addValue("userId", userId);
        if (cursor != null) {
            sql.append(" AND (f.created_at, f.topic_id) < (:cursorAt, :cursorId)");
            params.addValue("cursorAt", java.sql.Timestamp.from(cursor.at()));
            params.addValue("cursorId", cursor.id());
        }
        sql.append(" ORDER BY f.created_at DESC, f.topic_id DESC LIMIT :limit");
        return jdbc.query(sql.toString(), params,
                (rs, rowNum) -> new FavoriteRecord(mapRow(rs, rowNum), JdbcForumBoardAdapter.instant(rs, "favorited_at")));
    }

    @Override
    public long countPublishedByAuthor(long authorId) {
        Long count = jdbc.queryForObject("""
                SELECT count(*) FROM forum.topic WHERE author_id = :authorId AND status = 'PUBLISHED'
                """, Map.of("authorId", authorId), Long.class);
        return count == null ? 0 : count;
    }

    @Override
    @Transactional
    public boolean updateContent(long topicId, TopicContentPatch patch) {
        StringBuilder set = new StringBuilder();
        MapSqlParameterSource params = new MapSqlParameterSource("id", topicId);
        appendSet(set, params, "board_id", "boardId", patch.boardId());
        appendSet(set, params, "type", "type", patch.type());
        appendSet(set, params, "title", "title", patch.title());
        appendSet(set, params, "content_html", "contentHtml", patch.contentHtml());
        appendSet(set, params, "cover_image", "coverImage", patch.coverImage());
        appendSet(set, params, "view_access", "viewAccess", patch.viewAccess());
        if (set.isEmpty()) return true;
        set.append("updated_at = CURRENT_TIMESTAMP, version = version + 1");
        return jdbc.update("UPDATE forum.topic SET " + set + " WHERE id = :id", params) > 0;
    }

    private static void appendSet(StringBuilder set, MapSqlParameterSource params,
                                  String column, String param, Object value) {
        if (value == null) return;
        set.append(column).append(" = :").append(param).append(", ");
        params.addValue(param, value);
    }

    @Override
    @Transactional
    public Optional<String> changeStatus(long topicId, java.util.Collection<String> fromStatuses, String toStatus) {
        return jdbc.query("""
                        WITH target AS (
                            SELECT id, board_id, status AS old_status, reply_count
                            FROM forum.topic
                            WHERE id = :id AND status IN (:fromStatuses)
                            FOR UPDATE
                        ), updated AS (
                            UPDATE forum.topic t
                            SET status = :toStatus, updated_at = CURRENT_TIMESTAMP, version = version + 1
                            FROM target
                            WHERE t.id = target.id
                            RETURNING target.old_status, target.board_id, target.reply_count
                        ), board_touch AS (
                            UPDATE forum.board b
                            SET topic_count = GREATEST(0, b.topic_count
                                    + CASE WHEN :toStatus = 'PUBLISHED' AND u.old_status <> 'PUBLISHED' THEN 1
                                           WHEN :toStatus <> 'PUBLISHED' AND u.old_status = 'PUBLISHED' THEN -1
                                           ELSE 0 END),
                                reply_count = GREATEST(0, b.reply_count
                                    + CASE WHEN :toStatus = 'PUBLISHED' AND u.old_status <> 'PUBLISHED' THEN u.reply_count
                                           WHEN :toStatus <> 'PUBLISHED' AND u.old_status = 'PUBLISHED' THEN -u.reply_count
                                           ELSE 0 END),
                                last_active_at = CASE WHEN :toStatus = 'PUBLISHED' THEN CURRENT_TIMESTAMP
                                                      ELSE b.last_active_at END,
                                updated_at = CURRENT_TIMESTAMP
                            FROM updated u
                            WHERE b.id = u.board_id
                        )
                        SELECT old_status FROM updated
                        """,
                        new MapSqlParameterSource("id", topicId)
                                .addValue("fromStatuses", fromStatuses)
                                .addValue("toStatus", toStatus),
                        (rs, i) -> rs.getString(1))
                .stream().findFirst();
    }

    @Override
    @Transactional
    public boolean updateModerationFlags(long topicId, String pinnedScope, Boolean featured, Boolean locked) {
        return jdbc.update("""
                UPDATE forum.topic
                SET pinned_scope = COALESCE(:pinnedScope, pinned_scope),
                    featured = COALESCE(:featured, featured),
                    locked = COALESCE(:locked, locked),
                    updated_at = CURRENT_TIMESTAMP, version = version + 1
                WHERE id = :id
                """, new MapSqlParameterSource("id", topicId)
                .addValue("pinnedScope", pinnedScope, java.sql.Types.VARCHAR)
                .addValue("featured", featured, java.sql.Types.BOOLEAN)
                .addValue("locked", locked, java.sql.Types.BOOLEAN)) > 0;
    }

    @Override
    public List<TopicRecord> pageForAdmin(String status, Long boardId, String keyword, int offset, int limit) {
        StringBuilder sql = new StringBuilder(SUMMARY_SELECT);
        MapSqlParameterSource params = adminFilters(sql, status, boardId, keyword);
        sql.append(" ORDER BY t.created_at DESC, t.id DESC LIMIT :limit OFFSET :offset");
        params.addValue("limit", limit).addValue("offset", offset);
        return jdbc.query(sql.toString(), params, ROW_MAPPER);
    }

    @Override
    public long countForAdmin(String status, Long boardId, String keyword) {
        StringBuilder sql = new StringBuilder("SELECT count(*) FROM forum.topic t JOIN forum.board b ON b.id = t.board_id");
        MapSqlParameterSource params = adminFilters(sql, status, boardId, keyword);
        Long count = jdbc.queryForObject(sql.toString(), params, Long.class);
        return count == null ? 0 : count;
    }

    /** 管理端过滤：status 为空时排除 DELETED；草稿是作者私有物，任何管理端列表都不出现。 */
    private static MapSqlParameterSource adminFilters(StringBuilder sql, String status, Long boardId, String keyword) {
        sql.append(" WHERE t.status <> 'DRAFT'");
        MapSqlParameterSource params = new MapSqlParameterSource();
        if (status == null || status.isBlank()) {
            sql.append(" AND t.status <> 'DELETED'");
        } else {
            sql.append(" AND t.status = :status");
            params.addValue("status", status);
        }
        if (boardId != null) {
            sql.append(" AND t.board_id = :boardId");
            params.addValue("boardId", boardId);
        }
        if (keyword != null && !keyword.isBlank()) {
            sql.append(" AND t.title ILIKE :keyword ESCAPE '\\'");
            params.addValue("keyword", "%" + escapeLike(keyword) + "%");
        }
        return params;
    }

    @Override
    public long countByStatus(String status) {
        Long count = jdbc.queryForObject(
                "SELECT count(*) FROM forum.topic WHERE status = :status",
                Map.of("status", status), Long.class);
        return count == null ? 0 : count;
    }

    @Override
    public List<TopicRecord> searchPublished(String keyword, int offset, int limit) {
        return jdbc.query(SUMMARY_SELECT + """
                        WHERE t.status = 'PUBLISHED'
                          AND (t.title ILIKE :keyword ESCAPE '\\' OR t.content_html ILIKE :keyword ESCAPE '\\')
                        ORDER BY t.last_reply_at DESC, t.id DESC
                        LIMIT :limit OFFSET :offset
                        """,
                new MapSqlParameterSource("keyword", "%" + escapeLike(keyword) + "%")
                        .addValue("limit", limit).addValue("offset", offset),
                ROW_MAPPER);
    }

    @Override
    public long countPublishedByKeyword(String keyword) {
        Long count = jdbc.queryForObject("""
                        SELECT count(*) FROM forum.topic t
                        WHERE t.status = 'PUBLISHED'
                          AND (t.title ILIKE :keyword ESCAPE '\\' OR t.content_html ILIKE :keyword ESCAPE '\\')
                        """,
                Map.of("keyword", "%" + escapeLike(keyword) + "%"), Long.class);
        return count == null ? 0 : count;
    }

    private static String escapeLike(String keyword) {
        return keyword.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    @Override
    public boolean tryMarkViewed(long topicId, String viewerKey, java.time.LocalDate day) {
        return jdbc.update("""
                INSERT INTO forum.topic_view_dedup (topic_id, viewer_key, viewed_on)
                VALUES (:topicId, :viewerKey, :day)
                ON CONFLICT DO NOTHING
                """, Map.of("topicId", topicId, "viewerKey", viewerKey, "day", day)) > 0;
    }

    @Override
    public int purgeViewMarksBefore(java.time.LocalDate day) {
        return jdbc.update("DELETE FROM forum.topic_view_dedup WHERE viewed_on < :day", Map.of("day", day));
    }

    @Override
    public void increaseViewCount(long topicId) {
        jdbc.update("""
                UPDATE forum.topic SET view_count = view_count + 1
                WHERE id = :id AND status = 'PUBLISHED'
                """, Map.of("id", topicId));
    }

    @Override
    public boolean hasFavorite(long topicId, long userId) {
        return exists("forum.topic_favorite", topicId, userId);
    }

    @Override
    @Transactional
    public Optional<ReactionResult> addFavorite(long topicId, long userId) {
        return toggleInsert("forum.topic_favorite", "favorite_count", topicId, userId);
    }

    @Override
    @Transactional
    public Optional<ReactionResult> removeFavorite(long topicId, long userId) {
        return toggleDelete("forum.topic_favorite", "favorite_count", topicId, userId);
    }

    @Override
    @Transactional
    public boolean acceptReply(long topicId, long replyId) {
        return jdbc.update("""
                UPDATE forum.topic
                SET accepted_reply_id = :replyId, updated_at = CURRENT_TIMESTAMP, version = version + 1
                WHERE id = :topicId AND type = 'QUESTION' AND status = 'PUBLISHED' AND accepted_reply_id IS NULL
                """, Map.of("topicId", topicId, "replyId", replyId)) > 0;
    }

    private boolean exists(String table, long topicId, long userId) {
        Boolean exists = jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM %s WHERE topic_id = :topicId AND user_id = :userId)
                """.formatted(table), Map.of("topicId", topicId, "userId", userId), Boolean.class);
        return Boolean.TRUE.equals(exists);
    }

    /** 点赞与收藏共用的原子 toggle：目标帖必须 PUBLISHED，计数同事务冗余维护。 */
    private Optional<ReactionResult> toggleInsert(String table, String counterColumn, long topicId, long userId) {
        return jdbc.query("""
                        WITH target AS (
                            SELECT id FROM forum.topic WHERE id = :topicId AND status = 'PUBLISHED'
                        ), inserted AS (
                            INSERT INTO %s (topic_id, user_id)
                            SELECT id, :userId FROM target
                            ON CONFLICT (topic_id, user_id) DO NOTHING
                            RETURNING 1
                        )
                        UPDATE forum.topic t
                        SET %s = t.%s + (SELECT count(*) FROM inserted),
                            updated_at = CURRENT_TIMESTAMP
                        FROM target
                        WHERE t.id = target.id
                        RETURNING t.%s
                        """.formatted(table, counterColumn, counterColumn, counterColumn),
                        Map.of("topicId", topicId, "userId", userId),
                        (rs, i) -> new ReactionResult(true, rs.getLong(1)))
                .stream().findFirst();
    }

    private Optional<ReactionResult> toggleDelete(String table, String counterColumn, long topicId, long userId) {
        return jdbc.query("""
                        WITH target AS (
                            SELECT id FROM forum.topic WHERE id = :topicId AND status = 'PUBLISHED'
                        ), deleted AS (
                            DELETE FROM %s r
                            USING target
                            WHERE r.topic_id = target.id AND r.user_id = :userId
                            RETURNING 1
                        )
                        UPDATE forum.topic t
                        SET %s = GREATEST(0, t.%s - (SELECT count(*) FROM deleted)),
                            updated_at = CURRENT_TIMESTAMP
                        FROM target
                        WHERE t.id = target.id
                        RETURNING t.%s
                        """.formatted(table, counterColumn, counterColumn, counterColumn),
                        Map.of("topicId", topicId, "userId", userId),
                        (rs, i) -> new ReactionResult(false, rs.getLong(1)))
                .stream().findFirst();
    }

    private static TopicRecord mapRow(ResultSet rs, int rowNum) throws SQLException {
        long acceptedReplyId = rs.getLong("accepted_reply_id");
        boolean hasAccepted = !rs.wasNull();
        return new TopicRecord(
                rs.getLong("id"),
                rs.getLong("board_id"),
                rs.getString("board_slug"),
                rs.getString("board_name"),
                rs.getLong("author_id"),
                rs.getString("type"),
                hasAccepted ? acceptedReplyId : null,
                rs.getString("title"),
                rs.getString("content_html"),
                rs.getString("cover_image"),
                rs.getString("status"),
                rs.getString("view_access"),
                rs.getBoolean("locked"),
                rs.getString("pinned_scope"),
                rs.getBoolean("featured"),
                rs.getLong("view_count"),
                rs.getLong("reply_count"),
                rs.getLong("favorite_count"),
                rs.getInt("score_total"),
                rs.getInt("hot_score"),
                rs.getString("board_view_access"),
                JdbcForumBoardAdapter.instant(rs, "last_reply_at"),
                JdbcForumBoardAdapter.instant(rs, "created_at")
        );
    }

    /**
     * 热度排序值 = 静态互动分 + 随时间衰减的新帖加成，对齐老站（子比）的
     * recommend_score / dynamic_score（inc/functions/bbs/inc/posts.php）：
     *
     *   静态分 = 浏览×1 + 收藏×10 + 回复×5 + 点赞×3 + 评分×10
     *            （点赞那项是我们加的：老站论坛没有点赞，只有评分）
     *   加成   = 以 M = max(静态分)+10 为起点分三段线性衰减
     *              ≤24 小时     M → 0.9M（按小时）
     *              24 小时~7 天 0.9M → 0.45M（按天）
     *              7 天~3 个月  0.45M → 0（按月，30 天算一个月）
     *              更久         0
     *   新帖的加成必然大于任何静态分，所以新帖一定排在最前，然后几个月内平滑退场。
     *
     * 结果落在 forum.topic.hot_score 上（有索引、能做游标分页），而不是查询时现算：
     * 加成是 now() 的函数，现算就用不上索引，翻页时排序键还会在两次请求之间漂移。
     * 老站同样是把排序结果缓存 10 分钟，语义一致。
     */
    private static final String HOT_SCORE_UPDATE = """
            WITH scored AS (
                SELECT id, created_at,
                       (view_count * 1 + favorite_count * 10 + reply_count * 5
                        + score_total * 10)::numeric AS static_score
                  FROM forum.topic
                 WHERE status = 'PUBLISHED'
            ), peak AS (
                SELECT COALESCE(MAX(static_score), 0) + 10 AS value FROM scored
            )
            UPDATE forum.topic t
               SET hot_score = ROUND(s.static_score + CASE
                     WHEN FLOOR(EXTRACT(EPOCH FROM (now() - s.created_at)) / 3600) <= 24
                         THEN p.value - FLOOR(EXTRACT(EPOCH FROM (now() - s.created_at)) / 3600)
                                        * (p.value * 0.10 / 24)
                     WHEN FLOOR(EXTRACT(EPOCH FROM (now() - INTERVAL '24 hours' - s.created_at)) / 86400) <= 7
                         THEN p.value * 0.90
                              - FLOOR(EXTRACT(EPOCH FROM (now() - INTERVAL '24 hours' - s.created_at)) / 86400)
                                * (p.value * 0.90 * 0.50 / 7)
                     WHEN FLOOR(EXTRACT(EPOCH FROM (now() - INTERVAL '7 days' - s.created_at)) / 2592000) <= 3
                         THEN p.value * 0.45
                              - FLOOR(EXTRACT(EPOCH FROM (now() - INTERVAL '7 days' - s.created_at)) / 2592000)
                                * (p.value * 0.45 / 3)
                     ELSE 0
                   END)
              FROM scored s, peak p
             WHERE t.id = s.id
            """;

    @Override
    public List<TopicRecord> listByStatusForBoards(String status, Collection<Long> boardIds,
                                                   StreamCursor cursor, int limit) {
        StringBuilder sql = new StringBuilder(SUMMARY_SELECT).append(" WHERE t.status = :status");
        MapSqlParameterSource params = new MapSqlParameterSource("status", status).addValue("limit", limit);
        if (boardIds != null && !boardIds.isEmpty()) {
            sql.append(" AND t.board_id IN (:boardIds)");
            params.addValue("boardIds", boardIds);
        }
        if (cursor != null) {
            // 待审队列是正序（先到先审），所以游标比较方向与时间流相反
            sql.append(" AND (t.created_at, t.id) > (:cursorAt, :cursorId)");
            params.addValue("cursorAt", java.sql.Timestamp.from(cursor.at()));
            params.addValue("cursorId", cursor.id());
        }
        sql.append(" ORDER BY t.created_at, t.id LIMIT :limit");
        return jdbc.query(sql.toString(), params, ROW_MAPPER);
    }

    @Override
    @Transactional
    public boolean moveToBoard(long topicId, long targetBoardId) {
        Long sourceBoardId = jdbc.query("SELECT board_id FROM forum.topic WHERE id = :id",
                Map.of("id", topicId), rs -> rs.next() ? rs.getLong("board_id") : null);
        if (sourceBoardId == null || sourceBoardId == targetBoardId) return false;

        int moved = jdbc.update("UPDATE forum.topic SET board_id = :target WHERE id = :id",
                Map.of("target", targetBoardId, "id", topicId));
        if (moved == 0) return false;

        // 计数按明细重算而不是加减：移动是低频动作，一次全量重算换来的是"永远不会飘"
        jdbc.update("""
                UPDATE forum.board b
                   SET topic_count = (SELECT count(*) FROM forum.topic t
                                       WHERE t.board_id = b.id AND t.status = 'PUBLISHED'),
                       reply_count = (SELECT count(*) FROM forum.reply r
                                        JOIN forum.topic t ON t.id = r.topic_id
                                       WHERE t.board_id = b.id AND r.status = 'PUBLISHED'
                                         AND t.status = 'PUBLISHED')
                 WHERE b.id IN (:source, :target)
                """, Map.of("source", sourceBoardId, "target", targetBoardId));
        return true;
    }

    @Override
    public void syncHotScore(long topicId) {
        jdbc.update(HOT_SCORE_UPDATE + " AND t.id = :topicId", Map.of("topicId", topicId));
    }

    @Override
    public int syncAllHotScores() {
        return jdbc.update(HOT_SCORE_UPDATE, Map.of());
    }
}
