package com.eypasoft.euframe.forum.adapter.out.persistence;

import com.eypasoft.euframe.common.model.TimelineBound;
import com.eypasoft.euframe.common.utils.JdbcValues;
import com.eypasoft.euframe.common.utils.SqlLikePatterns;
import com.eypasoft.euframe.forum.application.port.out.ForumContentSanitizerPort;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort;
import com.eypasoft.euframe.forum.application.query.ForumSearchViewer;
import com.eypasoft.euframe.user.api.AccountStandingSql;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

@Repository
public class JdbcForumTopicAdapter implements ForumTopicPersistencePort {
    /** 作者账号没被封禁（判定归用户模块）。封禁账号的帖子不进任何公开列表；打开链接时由应用层换成屏蔽提示。 */
    private static final String AUTHOR_IN_GOOD_STANDING = AccountStandingSql.inGoodStanding("t.author_id");

    /** 公开列出的帖子：已发布，且作者没被封禁。列表、搜索、收藏、主页计数都用这一条。 */
    private static final String LISTED = "t.status = 'PUBLISHED' AND " + AUTHOR_IN_GOOD_STANDING;

    /** 流查询只取正文前 500 字符供摘要，避免整页大字段搬运。 */
    private static final String SUMMARY_SELECT = """
            SELECT t.id, t.board_id, b.slug AS board_slug, b.name AS board_name,
                   t.author_id, t.type, t.accepted_reply_id, t.title,
                   LEFT(t.content_html, 500) AS content_html, t.cover_image,
                   t.status, t.view_access, t.locked, t.pinned_scope, t.featured,
                   t.view_count, t.reply_count, t.favorite_count, t.score_total, t.hot_score,
                   t.version,
                   b.view_access AS board_view_access,
                   (b.status = 'ACTIVE') AS board_active,
                   t.last_reply_at, t.created_at, t.published_at, t.preview_images,
                   %s AS author_in_good_standing
            FROM forum.topic t
            JOIN forum.board b ON b.id = t.board_id
            """.formatted(AUTHOR_IN_GOOD_STANDING);

    private static final String DETAIL_SELECT = SUMMARY_SELECT
            .replace("LEFT(t.content_html, 500) AS content_html", "t.content_html");

    private static final RowMapper<TopicRecord> ROW_MAPPER = JdbcForumTopicAdapter::mapRow;
    /** 与 forum.topic 的 ck_forum_topic_preview_images 一致。 */
    private static final int PREVIEW_IMAGE_LIMIT = 9;

    private final NamedParameterJdbcTemplate jdbc;
    private final ForumContentSanitizerPort sanitizer;

    public JdbcForumTopicAdapter(NamedParameterJdbcTemplate jdbc, ForumContentSanitizerPort sanitizer) {
        this.jdbc = jdbc;
        this.sanitizer = sanitizer;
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
                        WHERE %s AND %s%s%s
                        ORDER BY CASE t.pinned_scope WHEN 'GLOBAL' THEN 0 ELSE 1 END, t.last_reply_at DESC
                        LIMIT 10
                        """.formatted(LISTED, scopeCondition, filterClause(filter), BOARD_ACCESS_CLAUSE),
                params, ROW_MAPPER);
    }

    /**
     * 版块级阅读权限过滤：受限版块的帖子不该出现在没资格的人的列表里。
     * 帖子级 view_access 是"列出来、正文上锁"，版块级是"根本不列出来"——
     * 老站 plate 的 allow_view 就是后者的语义。
     */
    // 前导换行必须显式写：文本块会剥掉整块的公共缩进，靠首行空格拼接会拼出 `TRUEAND`
    private static final String BOARD_ACCESS_CLAUSE = "\n AND " + ForumStreamVisibilitySql.BOARD_ACCESS;

    private static String subjectClause(Long subjectId) {
        return subjectId == null ? "" : """
                \n AND EXISTS (SELECT 1 FROM forum.topic_tag tt JOIN forum.tag g ON g.id = tt.tag_id
                               WHERE tt.topic_id = t.id AND g.id = :subjectId AND g.kind = 'TOPIC')
                """;
    }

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
        return listStream(boardId, sort, filter, viewerId, viewerVip, cursor, limit, null);
    }

    @Override
    public List<TopicRecord> listStream(Long boardId, StreamSort sort, StreamFilter filter, Long viewerId,
                                        boolean viewerVip, StreamCursor cursor, int limit, Long subjectId) {
        if (isViewerScoped(filter) && viewerId == null) return List.of();
        String sortExpr = switch (sort) {
            case NEWEST -> "t.created_at";
            case HOT -> HOT_SCORE;
            case SCORE -> "t.score_total";
            case LATEST_REPLY -> "t.last_reply_at";
        };
        StringBuilder sql = new StringBuilder(SUMMARY_SELECT).append(" WHERE ").append(LISTED);
        MapSqlParameterSource params = new MapSqlParameterSource("limit", limit)
                .addValue("subjectId", subjectId)
                .addValue("viewerId", viewerId)
                .addValue("viewerVip", viewerVip);

        if (subjectId != null) {
            if (boardId != null) {
                sql.append(" AND t.board_id = :boardId");
                params.addValue("boardId", boardId);
            }
        } else if (boardId == null) {
            // 全站流只把全局置顶挪去置顶区；版块置顶帖仍按时间线出现
            sql.append(" AND t.pinned_scope <> 'GLOBAL'");
        } else {
            sql.append(" AND t.board_id = :boardId AND t.pinned_scope = 'NONE'");
            params.addValue("boardId", boardId);
        }
        sql.append(filterClause(filter)).append(BOARD_ACCESS_CLAUSE).append(subjectClause(subjectId));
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
    public Optional<String> findStatus(long topicId) {
        return jdbc.queryForList("SELECT status FROM forum.topic WHERE id = :id", Map.of("id", topicId), String.class)
                .stream().findFirst();
    }

    @Override
    public Optional<TopicRecord> findByIdForUpdate(long topicId) {
        return jdbc.query(DETAIL_SELECT + " WHERE t.id = :id FOR UPDATE OF t", Map.of("id", topicId), ROW_MAPPER)
                .stream().findFirst();
    }

    @Override
    public void lockAuthorPostingWindow(long authorId) {
        jdbc.queryForObject("SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(:key, 0))",
                Map.of("key", "forum:topic-submission:" + authorId), Integer.class);
    }

    @Override
    public long countSubmittedBetween(long authorId, Instant fromInclusive, Instant toExclusive) {
        Long count = jdbc.queryForObject("""
                SELECT count(*)
                FROM forum.topic
                WHERE author_id = :authorId
                  AND status <> 'DRAFT'
                  AND ((created_at >= :fromAt AND created_at < :toAt)
                       OR (published_at >= :fromAt AND published_at < :toAt))
                """, new MapSqlParameterSource()
                .addValue("authorId", authorId)
                .addValue("fromAt", java.sql.Timestamp.from(fromInclusive))
                .addValue("toAt", java.sql.Timestamp.from(toExclusive)), Long.class);
        return count == null ? 0L : count;
    }

    @Override
    public List<TopicRecord> listRelated(long boardId, long excludeId, int limit) {
        if (limit <= 0) return List.of();
        long perTagLimit = Math.max(limit * 40L, 200L);
        return jdbc.query("""
                WITH candidate_hits AS (
                    SELECT hit.topic_id
                      FROM forum.topic_tag src
                      CROSS JOIN LATERAL (
                          SELECT dst.topic_id
                            FROM forum.topic_tag dst
                           WHERE dst.tag_id = src.tag_id
                             AND dst.topic_id <> :excludeId
                           ORDER BY dst.topic_id DESC
                           LIMIT :perTagLimit
                      ) hit
                     WHERE src.topic_id = :excludeId
                ), tagged AS MATERIALIZED (
                    SELECT t.id, matched.shared_tags, t.last_reply_at
                      FROM (
                          SELECT topic_id, count(*) AS shared_tags
                            FROM candidate_hits
                           GROUP BY topic_id
                      ) matched
                      JOIN forum.topic t ON t.id = matched.topic_id
                     WHERE %1$s AND t.board_id = :boardId
                     ORDER BY matched.shared_tags DESC, t.last_reply_at DESC, t.id DESC
                     LIMIT :limit
                ), fallback AS (
                    SELECT t.id, 0::bigint AS shared_tags, t.last_reply_at
                      FROM forum.topic t
                     WHERE %1$s
                       AND t.board_id = :boardId
                       AND t.id <> :excludeId
                       AND NOT EXISTS (SELECT 1 FROM tagged tg WHERE tg.id = t.id)
                     ORDER BY t.last_reply_at DESC, t.id DESC
                     LIMIT GREATEST(0, :limit - (SELECT count(*) FROM tagged))
                ), picked AS MATERIALIZED (
                    SELECT id, shared_tags, last_reply_at FROM tagged
                    UNION ALL
                    SELECT id, shared_tags, last_reply_at FROM fallback
                    LIMIT :limit
                )
                """.formatted(LISTED)
                + SUMMARY_SELECT
                + " JOIN picked ON picked.id = t.id ORDER BY picked.shared_tags DESC, picked.last_reply_at DESC, t.id DESC",
                Map.of("boardId", boardId, "excludeId", excludeId, "limit", limit, "perTagLimit", perTagLimit),
                ROW_MAPPER);
    }

    @Override
    @Transactional
    public long insertTopic(NewTopic topic) {
        Long id = jdbc.queryForObject("""
                WITH created AS (
                    INSERT INTO forum.topic (board_id, author_id, type, title, content_html, search_text, preview_images,
                                             cover_image, status, view_access, published_at)
                    VALUES (:boardId, :authorId, :type, :title, :contentHtml, :searchText, :previewImages,
                            :coverImage, :status, :viewAccess, CASE WHEN :status = 'PUBLISHED' THEN CURRENT_TIMESTAMP END)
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
                .addValue("searchText", searchText(topic.contentHtml()))
                .addValue("previewImages", previewImages(topic.contentHtml()))
                .addValue("coverImage", topic.coverImage())
                .addValue("status", topic.status())
                .addValue("viewAccess", topic.viewAccess()), Long.class);
        return id == null ? 0 : id;
    }

    @Override
    public List<TopicRecord> listByAuthor(long authorId, java.util.Collection<String> statuses,
                                          StreamCursor cursor, int limit, ForumSearchViewer viewer) {
        StringBuilder sql = new StringBuilder(SUMMARY_SELECT)
                .append(" WHERE t.author_id = :authorId AND t.status IN (:statuses) AND ").append(AUTHOR_IN_GOOD_STANDING)
                .append(" AND ").append(SEARCH_BOARD_ACCESS);
        MapSqlParameterSource params = baseSearchViewerParameters(viewer).addValue("limit", limit)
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

    /**
     * 关注动态：对每位作者沿 idx_forum_topic_author_published 各取最新的 limit 条，归并后只对最终的
     * limit 条回表取摘要字段。成本只和「关注人数 × 页大小」有关，与各人发过多少帖无关
     * （同 JdbcContentFeedReader 的作者时间线，理由见那里）。
     */
    @Override
    public List<TopicRecord> listPublishedByAuthors(Collection<Long> authorIds, TimelineBound before,
                                                    int limit, ForumSearchViewer viewer) {
        ForumSearchViewer current = viewer == null ? ForumSearchViewer.anonymous() : viewer;
        MapSqlParameterSource params = new MapSqlParameterSource("authorIds", authorIds)
                .addValue("viewerId", current.userId())
                .addValue("viewerVip", current.vip())
                .addValue("limit", limit);
        String bound = "";
        if (before != null) {
            bound = " AND (t.published_at, t.id) < (:beforeAt, :beforeId)";
            params.addValue("beforeAt", java.sql.Timestamp.from(before.at()));
            params.addValue("beforeId", before.idBelow());
        }
        String sql = "WITH picked AS MATERIALIZED ("
                + " SELECT p.id FROM unnest(CAST(ARRAY[:authorIds] AS bigint[])) AS followed(author_id)"
                + " CROSS JOIN LATERAL (SELECT t.id, t.published_at FROM forum.topic t"
                + " JOIN forum.board b ON b.id = t.board_id"
                + " WHERE " + LISTED + " AND t.author_id = followed.author_id" + BOARD_ACCESS_CLAUSE + bound
                + " ORDER BY t.published_at DESC, t.id DESC LIMIT :limit) p"
                + " ORDER BY p.published_at DESC, p.id DESC LIMIT :limit) "
                + SUMMARY_SELECT + " JOIN picked ON picked.id = t.id ORDER BY t.published_at DESC, t.id DESC";
        return jdbc.query(sql, params, ROW_MAPPER);
    }

    @Override
    public List<FavoriteRecord> listFavorites(long userId, StreamCursor cursor, int limit, ForumSearchViewer viewer) {
        StringBuilder sql = new StringBuilder(SUMMARY_SELECT
                .replace("FROM forum.topic t", "FROM forum.topic_favorite f JOIN forum.topic t ON t.id = f.topic_id")
                .replace("t.created_at", "t.created_at, f.created_at AS favorited_at"))
                .append(" WHERE f.user_id = :userId AND ").append(LISTED).append(" AND ").append(SEARCH_BOARD_ACCESS);
        MapSqlParameterSource params = baseSearchViewerParameters(viewer).addValue("limit", limit)
                .addValue("userId", userId);
        if (cursor != null) {
            sql.append(" AND (f.created_at, f.topic_id) < (:cursorAt, :cursorId)");
            params.addValue("cursorAt", java.sql.Timestamp.from(cursor.at()));
            params.addValue("cursorId", cursor.id());
        }
        sql.append(" ORDER BY f.created_at DESC, f.topic_id DESC LIMIT :limit");
        return jdbc.query(sql.toString(), params,
                (rs, rowNum) -> new FavoriteRecord(mapRow(rs, rowNum), JdbcValues.timestampInstant(rs, "favorited_at")));
    }

    @Override
    public long countPublishedByAuthor(long authorId) {
        Long count = jdbc.queryForObject(
                "SELECT count(*) FROM forum.topic t WHERE t.author_id = :authorId AND " + LISTED,
                Map.of("authorId", authorId), Long.class);
        return count == null ? 0 : count;
    }

    @Override
    @Transactional(readOnly = true)
    public long countFavoritesByUser(long userId) {
        // 与 listFavorites 同一条可见性口径（已发布、作者正常），否则「收藏 5 个」点进去只有 3 个。
        // 走 idx_forum_topic_favorite_user 取该用户的收藏，再逐条确认帖子还在。
        Long count = jdbc.queryForObject("""
                SELECT count(*)
                FROM forum.topic_favorite f
                JOIN forum.topic t ON t.id = f.topic_id
                WHERE f.user_id = :userId AND %s
                """.formatted(LISTED), Map.of("userId", userId), Long.class);
        return count == null ? 0 : count;
    }

    @Override
    @Transactional(readOnly = true)
    public UserTopicCounts countUserTopics(long userId, boolean includeFavorites) {
        if (!includeFavorites) {
            return new UserTopicCounts(countPublishedByAuthor(userId), 0L);
        }
        return jdbc.queryForObject("""
                SELECT
                    (SELECT count(*) FROM forum.topic t WHERE t.author_id = :userId AND %1$s) AS published_count,
                    (SELECT count(*)
                     FROM forum.topic_favorite f
                     JOIN forum.topic t ON t.id = f.topic_id
                     WHERE f.user_id = :userId AND %1$s) AS favorite_count
                """.formatted(LISTED), Map.of("userId", userId),
                (rs, rowNum) -> new UserTopicCounts(rs.getLong("published_count"), rs.getLong("favorite_count")));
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
        if (patch.contentHtml() != null) {
            appendSet(set, params, "search_text", "searchText", searchText(patch.contentHtml()));
            appendSet(set, params, "preview_images", "previewImages", previewImages(patch.contentHtml()));
        }
        appendSet(set, params, "cover_image", "coverImage", patch.coverImage());
        appendSet(set, params, "view_access", "viewAccess", patch.viewAccess());
        if (set.isEmpty()) return true;
        set.append("updated_at = CURRENT_TIMESTAMP, version = version + 1");
        if (patch.expectedVersion() != null) params.addValue("expectedVersion", patch.expectedVersion());
        String versionPredicate = patch.expectedVersion() == null ? "" : " AND version = :expectedVersion";
        return jdbc.update("UPDATE forum.topic SET " + set + " WHERE id = :id" + versionPredicate, params) > 0;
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
                            SET status = :toStatus,
                                -- 只在第一次发布时记时间：隐藏后恢复、删除后恢复都留在原来的位置，
                                -- 不会被当成新帖顶到粉丝的关注动态最前面
                                published_at = CASE WHEN :toStatus = 'PUBLISHED'
                                                    THEN COALESCE(t.published_at, CURRENT_TIMESTAMP)
                                                    ELSE t.published_at END,
                                updated_at = CURRENT_TIMESTAMP, version = version + 1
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
        StringBuilder sql = new StringBuilder("WITH selected AS MATERIALIZED (SELECT t.id, t.created_at FROM forum.topic t");
        MapSqlParameterSource params = adminFilters(sql, status, boardId, keyword);
        sql.append(" ORDER BY t.created_at DESC, t.id DESC LIMIT :limit OFFSET :offset)\n")
                .append(SUMMARY_SELECT)
                .append(" JOIN selected s ON s.id = t.id ORDER BY s.created_at DESC, s.id DESC");
        params.addValue("limit", limit).addValue("offset", offset);
        return jdbc.query(sql.toString(), params, ROW_MAPPER);
    }

    @Override
    public long countForAdmin(String status, Long boardId, String keyword) {
        StringBuilder sql = new StringBuilder("SELECT count(*) FROM forum.topic t");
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
            params.addValue("keyword", "%" + SqlLikePatterns.escape(keyword) + "%");
        }
        return params;
    }

    @Override
    public List<TopicRecord> searchPublished(String keyword, long offset, int limit, ForumSearchViewer viewer) {
        MapSqlParameterSource params = baseSearchViewerParameters(viewer)
                .addValue("limit", limit)
                .addValue("offset", offset);
        List<String> tokens = splitForumTokens(keyword);
        String matchWhere = buildForumKeywordWhere(tokens, params);
        String relevance = buildForumRelevanceOrder(keyword, tokens, params);
        String tagMatchedCte = buildTagMatchedCte(tokens);
        String tagMatchedJoin = tokens.isEmpty() ? "" : "    LEFT JOIN tag_matched tm ON tm.topic_id = t.id\n";
        String sql = "WITH " + tagMatchedCte + "selected AS MATERIALIZED (\n"
                + "    SELECT t.id, " + relevance + " AS relevance_rank, t.last_reply_at\n"
                + "    FROM forum.topic t\n"
                + "    JOIN forum.board b ON b.id = t.board_id\n"
                + tagMatchedJoin
                + "    WHERE " + LISTED + " AND " + SEARCH_BOARD_ACCESS + " AND " + matchWhere + "\n"
                + "    ORDER BY relevance_rank DESC, t.last_reply_at DESC, t.id DESC\n"
                + "    LIMIT :limit OFFSET :offset\n"
                + ")\n"
                + SUMMARY_SELECT.replace("LEFT(t.content_html, 500)",
                        "CASE WHEN " + SEARCH_BODY_ACCESS + " THEN LEFT(t.search_text, 500) ELSE '' END")
                + " JOIN selected s ON s.id = t.id\n"
                + "ORDER BY s.relevance_rank DESC, s.last_reply_at DESC, s.id DESC\n";
        return jdbc.query(sql, params, ROW_MAPPER);
    }

    @Override
    public long countPublishedByKeyword(String keyword, ForumSearchViewer viewer) {
        MapSqlParameterSource params = baseSearchViewerParameters(viewer);
        String matchWhere = buildForumKeywordWhere(splitForumTokens(keyword), params);
        Long count = jdbc.queryForObject("SELECT count(*) FROM forum.topic t JOIN forum.board b ON b.id = t.board_id"
                + "\nWHERE " + LISTED + " AND " + SEARCH_BOARD_ACCESS + " AND " + matchWhere, params, Long.class);
        return count == null ? 0 : count;
    }

    /**
     * 按外部搜索引擎召回的有序帖子 ID 批量回填卡片，同时强制复核作者状态、版块访问门槛与受限正文脱敏。
     */
    public List<TopicRecord> hydratePublishedForSearch(List<Long> orderedIds, ForumSearchViewer viewer) {
        if (orderedIds == null || orderedIds.isEmpty()) return List.of();
        MapSqlParameterSource params = baseSearchViewerParameters(viewer).addValue("topicIds", orderedIds);
        List<TopicRecord> loaded = jdbc.query(SUMMARY_SELECT.replace("LEFT(t.content_html, 500)",
                "CASE WHEN " + SEARCH_BODY_ACCESS + " THEN LEFT(t.search_text, 500) ELSE '' END")
                + "\nWHERE t.id IN (:topicIds) AND " + LISTED + " AND " + SEARCH_BOARD_ACCESS,
                params,
                ROW_MAPPER);
        if (loaded.isEmpty()) return List.of();
        Map<Long, TopicRecord> byId = new LinkedHashMap<>(loaded.size());
        for (TopicRecord record : loaded) {
            byId.put(record.id(), record);
        }
        List<TopicRecord> ordered = new ArrayList<>(loaded.size());
        for (Long id : orderedIds) {
            TopicRecord matched = byId.get(id);
            if (matched != null) ordered.add(matched);
        }
        return List.copyOf(ordered);
    }

    private static final String SEARCH_PRIVILEGED = searchPrivileged("t");
    private static final String SEARCH_BODY_ACCESS = searchBodyAccess("t");
    private static final String SEARCH_BODY_ACCESS_MATCHED = searchBodyAccess("matched");
    private static final String SEARCH_BOARD_ACCESS = "(" + SEARCH_PRIVILEGED + " OR (b.status = 'ACTIVE' AND " + """
            (b.view_access = 'PUBLIC' OR (b.view_access = 'SIGNIN' AND CAST(:viewerId AS bigint) IS NOT NULL)
             OR (b.view_access = 'VIP' AND :vip))))
            """;

    private static String searchPrivileged(String topicAlias) {
        return """
                (:moderator OR %1$s.author_id = :viewerId OR (CAST(:viewerId AS bigint) IS NOT NULL
                    AND %1$s.board_id = ANY(ARRAY(SELECT bm.board_id FROM forum.board_moderator bm WHERE bm.user_id = :viewerId))))
                """.formatted(topicAlias);
    }

    private static String searchBodyAccess(String topicAlias) {
        return "(" + searchPrivileged(topicAlias) + " OR " + """
                (%1$s.view_access = 'PUBLIC'
                 OR (%1$s.view_access = 'SIGNIN' AND CAST(:viewerId AS bigint) IS NOT NULL)
                 OR (%1$s.view_access = 'VIP' AND :vip)
                 OR (%1$s.view_access = 'REPLY' AND CAST(:viewerId AS bigint) IS NOT NULL
                     AND EXISTS (SELECT 1 FROM forum.reply r
                         WHERE r.topic_id = %1$s.id AND r.author_id = :viewerId AND r.status = 'PUBLISHED'))))
                """.formatted(topicAlias);
    }

    private static MapSqlParameterSource baseSearchViewerParameters(ForumSearchViewer viewer) {
        ForumSearchViewer current = viewer == null ? ForumSearchViewer.anonymous() : viewer;
        return new MapSqlParameterSource()
                .addValue("viewerId", current.userId())
                .addValue("vip", current.vip())
                .addValue("moderator", current.moderator());
    }

    private static String buildTagMatchedCte(List<String> tokens) {
        if (tokens.isEmpty()) return "";
        List<String> predicates = new ArrayList<>(tokens.size());
        for (int index = 0; index < tokens.size(); index++) {
            predicates.add("tg.name ILIKE :fkw_" + index + " ESCAPE '\\'");
        }
        return "tag_matched AS MATERIALIZED (\n"
                + "    SELECT DISTINCT tt.topic_id\n"
                + "    FROM forum.topic_tag tt\n"
                + "    JOIN forum.tag tg ON tg.id = tt.tag_id\n"
                + "    WHERE " + String.join(" OR ", predicates) + "\n"
                + "),\n";
    }

    private static String buildForumKeywordWhere(List<String> tokens, MapSqlParameterSource params) {
        if (tokens.isEmpty()) return "FALSE";
        List<String> clauses = new ArrayList<>(tokens.size());
        for (int index = 0; index < tokens.size(); index++) {
            String param = "fkw_" + index;
            params.addValue(param, "%" + SqlLikePatterns.escape(tokens.get(index)) + "%");
            clauses.add("t.id IN ("
                    + "SELECT matched.id FROM forum.topic matched"
                    + " WHERE matched.status = 'PUBLISHED' AND matched.title ILIKE :" + param + " ESCAPE '\\'"
                    + " UNION "
                    + "SELECT matched.id FROM forum.topic matched"
                    + " WHERE matched.status = 'PUBLISHED' AND matched.search_text ILIKE :" + param + " ESCAPE '\\'"
                    + " AND " + SEARCH_BODY_ACCESS_MATCHED
                    + " UNION "
                    + "SELECT tt.topic_id FROM forum.topic_tag tt JOIN forum.tag tg ON tg.id = tt.tag_id"
                    + " WHERE tg.name ILIKE :" + param + " ESCAPE '\\'"
                    + ")");
        }
        return "(" + String.join(" AND ", clauses) + ")";
    }

    private static String buildForumRelevanceOrder(String keyword, List<String> tokens, MapSqlParameterSource params) {
        String trimmed = keyword == null ? "" : keyword.trim();
        params.addValue("exactTopicLower", trimmed.toLowerCase(Locale.ROOT));
        params.addValue("prefixTopicPattern", SqlLikePatterns.escape(trimmed) + "%");
        params.addValue("phraseTopicPattern", "%" + SqlLikePatterns.escape(trimmed) + "%");
        List<String> titleAll = new ArrayList<>(tokens.size());
        for (int index = 0; index < tokens.size(); index++) {
            String param = "fkw_" + index;
            titleAll.add("t.title ILIKE :" + param + " ESCAPE '\\'");
        }
        String allTitleExpr = titleAll.isEmpty() ? "FALSE" : String.join(" AND ", titleAll);
        String anyTagExpr = tokens.isEmpty() ? "FALSE" : "tm.topic_id IS NOT NULL";
        return """
                CASE
                    WHEN lower(t.title) = :exactTopicLower THEN 400
                    WHEN t.title ILIKE :prefixTopicPattern ESCAPE '\\' THEN 300
                    WHEN t.title ILIKE :phraseTopicPattern ESCAPE '\\' OR (%s) THEN 200
                    WHEN (%s) THEN 100
                    ELSE 0
                END
                """.formatted(allTitleExpr, anyTagExpr);
    }

    private static List<String> splitForumTokens(String keyword) {
        if (keyword == null || keyword.isBlank()) return List.of();
        String[] raw = keyword.trim().split("\\s+");
        LinkedHashSet<String> unique = new LinkedHashSet<>();
        for (String part : raw) {
            if (!part.isBlank()) {
                unique.add(part.trim());
                if (unique.size() >= 6) break;
            }
        }
        return List.copyOf(unique);
    }

    private String searchText(String html) {
        return sanitizer.toExcerpt(sanitizer.stripHiddenBlocks(html), Integer.MAX_VALUE);
    }

    /** 与 search_text 一并作为正文的可重建派生投影随写入同步重算。 */
    private SqlArrayValue previewImages(String html) {
        return new SqlArrayValue("text", sanitizer.previewImages(html, PREVIEW_IMAGE_LIMIT).toArray());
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
        return jdbc.update("""
                WITH batch AS (
                    SELECT ctid FROM forum.topic_view_dedup WHERE viewed_on < :day
                    ORDER BY viewed_on LIMIT 5000 FOR UPDATE SKIP LOCKED
                )
                DELETE FROM forum.topic_view_dedup WHERE ctid IN (SELECT ctid FROM batch)
                """, Map.of("day", day));
    }

    @Override
    public void increaseViewCount(long topicId) {
        jdbc.update("""
                UPDATE forum.topic SET view_count = view_count + 1
                WHERE id = :id AND status = 'PUBLISHED'
                """, Map.of("id", topicId));
    }

    @Override
    public boolean recordUniqueView(long topicId, String viewerKey, java.time.LocalDate day) {
        return jdbc.update("""
                WITH marked AS (
                    INSERT INTO forum.topic_view_dedup (topic_id, viewer_key, viewed_on)
                    VALUES (:topicId, :viewerKey, :day)
                    ON CONFLICT DO NOTHING
                    RETURNING 1
                )
                UPDATE forum.topic
                SET view_count = view_count + 1
                WHERE id = :topicId AND status = 'PUBLISHED' AND EXISTS (SELECT 1 FROM marked)
                """, Map.of("topicId", topicId, "viewerKey", viewerKey, "day", day)) > 0;
    }

    @Override
    public boolean hasFavorite(long topicId, long userId) {
        return exists("forum.topic_favorite", topicId, userId);
    }

    @Override
    public java.util.Set<Long> findFavoritedTopicIds(long userId, Collection<Long> topicIds) {
        return java.util.Set.copyOf(jdbc.queryForList("""
                SELECT topic_id FROM forum.topic_favorite
                WHERE user_id = :userId AND topic_id IN (:topicIds)
                """, new MapSqlParameterSource("userId", userId).addValue("topicIds", topicIds), Long.class));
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

    private static List<String> textArray(ResultSet rs, String column) throws SQLException {
        java.sql.Array value = rs.getArray(column);
        return value == null ? List.of() : List.of((String[]) value.getArray());
    }

    private static TopicRecord mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new TopicRecord(
                rs.getLong("id"),
                rs.getLong("board_id"),
                rs.getString("board_slug"),
                rs.getString("board_name"),
                rs.getLong("author_id"),
                rs.getString("type"),
                JdbcValues.nullableLong(rs, "accepted_reply_id"),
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
                JdbcValues.timestampInstant(rs, "last_reply_at"),
                JdbcValues.timestampInstant(rs, "created_at"),
                JdbcValues.timestampInstant(rs, "published_at"),
                textArray(rs, "preview_images"),
                rs.getBoolean("author_in_good_standing"),
                rs.getBoolean("board_active"),
                rs.getLong("version")
        );
    }

    /**
     * 更新论坛热度投影，供索引排序和游标分页使用。
     *
     * <p>静态互动分由浏览、收藏、回复、点赞和评分构成；新帖加成在一天、一周和三个月三个区间衰减。
     * 结果持久化到 {@code forum.topic.hot_score}，避免每次列表查询重新计算时间相关排序键。</p>
     */
    private static final String HOT_SCORE_UPDATE = """
            WITH scored AS (
                SELECT id, created_at,
                       (view_count::numeric + favorite_count::numeric * 10 + reply_count::numeric * 5
                        + score_total::numeric * 10) AS static_score
                  FROM forum.topic
                 WHERE status = 'PUBLISHED' AND id IN (:topicIds)
            ), peak AS (
                SELECT CAST(:peak AS numeric) AS value
            )
            UPDATE forum.topic t
               SET hot_score = LEAST(2147483647, GREATEST(-2147483648, ROUND(s.static_score + CASE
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
                   END)))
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

        // 移帖后按明细重算受影响版块的统计值。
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
        var peak = jdbc.queryForObject("SELECT peak FROM forum.hot_score_refresh WHERE singleton=1", Map.of(), java.math.BigDecimal.class);
        jdbc.update(HOT_SCORE_UPDATE, Map.of("topicIds", List.of(topicId), "peak", peak));
    }

    @Override
    @Transactional
    public int syncAllHotScores() {
        var state = jdbc.query("""
                SELECT cursor_id,peak FROM forum.hot_score_refresh
                WHERE singleton=1 AND next_run_at<=CURRENT_TIMESTAMP FOR UPDATE SKIP LOCKED
                """, Map.of(), (row, index) -> new HotScoreRefresh(row.getLong(1), row.getBigDecimal(2)));
        if (state.isEmpty()) return 0;
        var current = state.getFirst();
        var peak = current.cursorId() == 0 ? jdbc.queryForObject("""
                SELECT COALESCE((SELECT view_count::numeric + favorite_count::numeric * 10
                    + reply_count::numeric * 5 + score_total::numeric * 10
                    FROM forum.topic WHERE status='PUBLISHED'
                    ORDER BY (view_count::numeric + favorite_count::numeric * 10
                        + reply_count::numeric * 5 + score_total::numeric * 10) DESC LIMIT 1),0) + 10
                """, Map.of(), java.math.BigDecimal.class) : current.peak();
        var ids = jdbc.queryForList("""
                SELECT id FROM forum.topic WHERE status='PUBLISHED' AND id>:cursor ORDER BY id LIMIT 2000
                """, Map.of("cursor", current.cursorId()), Long.class);
        int updated = ids.isEmpty() ? 0 : jdbc.update(HOT_SCORE_UPDATE, Map.of("topicIds", ids, "peak", peak));
        boolean finished = ids.size() < 2000;
        jdbc.update("""
                UPDATE forum.hot_score_refresh SET cursor_id=:cursor,peak=:peak,
                    next_run_at=CASE WHEN :finished THEN CURRENT_TIMESTAMP + interval '10 minutes' ELSE CURRENT_TIMESTAMP END,
                    score_at=CURRENT_TIMESTAMP WHERE singleton=1
                """, Map.of("cursor", finished ? 0L : ids.getLast(), "peak", peak, "finished", finished));
        return updated;
    }

    private record HotScoreRefresh(long cursorId, java.math.BigDecimal peak) { }
}
