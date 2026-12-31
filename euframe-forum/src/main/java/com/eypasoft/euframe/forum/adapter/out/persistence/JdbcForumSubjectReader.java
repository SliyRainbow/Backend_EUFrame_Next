package com.eypasoft.euframe.forum.adapter.out.persistence;

import com.eypasoft.euframe.common.utils.SqlLikePatterns;
import com.eypasoft.euframe.forum.application.port.in.ForumSubjectUseCase.Subject;
import com.eypasoft.euframe.forum.application.port.out.ForumSubjectReader;
import com.eypasoft.euframe.forum.application.port.out.ForumSubjectSummaryPort;
import com.eypasoft.euframe.user.api.AccountStandingSql;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 社区跨帖话题（{@code kind = 'TOPIC'}）公开检索、热门聚合读取与物化汇总刷新适配器。
 *
 * <p>可见性契约：未置顶的普通话题必须至少拥有 1 篇对当前访客可见且作者状态正常的已发布帖子方可露出；
 * 后台开启 {@code pinned = true} 的官方置顶推荐话题支持 {@code 0 帖} 冷启动并在热门话题榜与发帖选择器顶部优先展示。</p>
 */
@Repository
public class JdbcForumSubjectReader implements ForumSubjectReader, ForumSubjectSummaryPort {
    private static final String SELECT_LIVE = """
            SELECT g.id, g.name, g.pinned, count(t.id) AS post_count
            FROM forum.tag g
            LEFT JOIN (
                forum.topic_tag tt
                JOIN forum.topic t ON t.id = tt.topic_id AND t.status = 'PUBLISHED' AND %s
                JOIN forum.board b ON b.id = t.board_id AND %s
            ) ON tt.tag_id = g.id
            WHERE g.kind = 'TOPIC'
            """.formatted(AccountStandingSql.inGoodStanding("t.author_id"), ForumStreamVisibilitySql.BOARD_ACCESS);

    private static final String SELECT_MATERIALIZED = """
            SELECT g.id, g.name, g.pinned, COALESCE(s.post_count, 0) AS post_count
            FROM forum.tag g
            LEFT JOIN forum.subject_discovery_summary s
                   ON s.tag_id = g.id AND s.visibility_tier = :tier
            WHERE g.kind = 'TOPIC'
              AND (g.pinned OR s.post_count > 0)
            """;

    private static final String REFRESH_SUMMARY_SQL = """
            WITH computed AS (
                SELECT tt.tag_id,
                       tiers.visibility_tier,
                       count(t.id) AS post_count,
                       COALESCE(sum(GREATEST(t.hot_score, 0)), 0) AS hot_score_sum,
                       max(t.last_reply_at) AS last_reply_at
                FROM forum.tag g
                JOIN forum.topic_tag tt ON tt.tag_id = g.id
                JOIN forum.topic t ON t.id = tt.topic_id
                    AND t.status = 'PUBLISHED'
                    AND %s
                JOIN forum.board b ON b.id = t.board_id
                    AND b.status = 'ACTIVE'
                JOIN (
                    VALUES
                        ('PUBLIC', 'PUBLIC'),
                        ('SIGNIN', 'PUBLIC'),
                        ('SIGNIN', 'SIGNIN'),
                        ('VIP', 'PUBLIC'),
                        ('VIP', 'SIGNIN'),
                        ('VIP', 'VIP')
                ) AS tiers(visibility_tier, board_access)
                    ON tiers.board_access = b.view_access
                WHERE g.kind = 'TOPIC'
                GROUP BY tt.tag_id, tiers.visibility_tier
            ),
            upserted AS (
                INSERT INTO forum.subject_discovery_summary (
                    tag_id, visibility_tier, post_count, hot_score_sum, last_reply_at, updated_at
                )
                SELECT c.tag_id, c.visibility_tier, c.post_count, c.hot_score_sum, c.last_reply_at, CURRENT_TIMESTAMP
                FROM computed c
                ON CONFLICT (visibility_tier, tag_id) DO UPDATE SET
                    post_count = EXCLUDED.post_count,
                    hot_score_sum = EXCLUDED.hot_score_sum,
                    last_reply_at = EXCLUDED.last_reply_at,
                    updated_at = EXCLUDED.updated_at
                WHERE forum.subject_discovery_summary.post_count IS DISTINCT FROM EXCLUDED.post_count
                   OR forum.subject_discovery_summary.hot_score_sum IS DISTINCT FROM EXCLUDED.hot_score_sum
                   OR forum.subject_discovery_summary.last_reply_at IS DISTINCT FROM EXCLUDED.last_reply_at
                RETURNING 1
            ),
            deleted AS (
                DELETE FROM forum.subject_discovery_summary s
                WHERE NOT EXISTS (
                    SELECT 1 FROM computed c
                    WHERE c.visibility_tier = s.visibility_tier
                      AND c.tag_id = s.tag_id
                )
                RETURNING 1
            )
            SELECT (SELECT count(*) FROM upserted) + (SELECT count(*) FROM deleted)
            """.formatted(AccountStandingSql.inGoodStanding("t.author_id"));

    private static final RowMapper<Subject> MAPPER = (rs, row) -> new Subject(
            rs.getString("id"),
            rs.getString("name"),
            rs.getLong("post_count"),
            rs.getBoolean("pinned")
    );

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcForumSubjectReader(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Subject> discover(String query, int limit, Long viewerId, boolean viewerVip) {
        String tier = resolveVisibilityTier(viewerId, viewerVip);
        if (tier == null) {
            return discoverLive(query, limit, viewerId, viewerVip);
        }
        var params = new MapSqlParameterSource("tier", tier)
                .addValue("limit", limit)
                .addValue("exact", query)
                .addValue("query", likePattern(query));
        String match = query.isEmpty() ? "" : "  AND g.name ILIKE :query ESCAPE '\\'\n";
        String exactOrder = query.isEmpty() ? "" : "CASE WHEN g.name = :exact THEN 0 ELSE 1 END,\n                         ";
        // 精确名称命中优先，其次为官方置顶推荐话题，再按物化可见帖子聚合热度、帖子数与最近活跃时间稳定排序。
        return jdbc.query(SELECT_MATERIALIZED + match + """
                ORDER BY %sg.pinned DESC,
                         COALESCE(s.hot_score_sum, 0) DESC,
                         COALESCE(s.post_count, 0) DESC,
                         s.last_reply_at DESC NULLS LAST,
                         g.id DESC
                LIMIT :limit
                """.formatted(exactOrder), params, MAPPER);
    }

    @Override
    public Optional<Subject> find(long id, Long viewerId, boolean viewerVip) {
        return jdbc.query(SELECT_LIVE + """
                 AND g.id = :id
                GROUP BY g.id, g.name, g.pinned
                HAVING g.pinned OR count(t.id) > 0
                """, viewer(viewerId, viewerVip).addValue("id", id), MAPPER).stream().findFirst();
    }

    @Override
    @Transactional
    public int refreshSubjectDiscoverySummary() {
        Integer affected = jdbc.queryForObject(REFRESH_SUMMARY_SQL, Map.of(), Integer.class);
        return affected == null ? 0 : affected;
    }

    private List<Subject> discoverLive(String query, int limit, Long viewerId, boolean viewerVip) {
        var params = viewer(viewerId, viewerVip)
                .addValue("limit", limit)
                .addValue("exact", query)
                .addValue("query", likePattern(query));
        String match = query.isEmpty() ? "" : " AND g.name ILIKE :query ESCAPE '\\'\n";
        return jdbc.query(SELECT_LIVE + match + """
                GROUP BY g.id, g.name, g.pinned
                HAVING g.pinned OR count(t.id) > 0
                ORDER BY CASE WHEN g.name = :exact THEN 0 ELSE 1 END,
                         g.pinned DESC,
                         COALESCE(sum(GREATEST(t.hot_score, 0)), 0) DESC,
                         count(t.id) DESC,
                         max(t.last_reply_at) DESC NULLS LAST,
                         g.id DESC
                LIMIT :limit
                """, params, MAPPER);
    }

    static String resolveVisibilityTier(Long viewerId, boolean viewerVip) {
        if (viewerId == null) {
            return viewerVip ? null : "PUBLIC";
        }
        return viewerVip ? "VIP" : "SIGNIN";
    }

    private static String likePattern(String query) {
        return "%" + SqlLikePatterns.escape(query) + "%";
    }

    private static MapSqlParameterSource viewer(Long id, boolean vip) {
        return new MapSqlParameterSource("viewerId", id).addValue("viewerVip", vip);
    }
}
