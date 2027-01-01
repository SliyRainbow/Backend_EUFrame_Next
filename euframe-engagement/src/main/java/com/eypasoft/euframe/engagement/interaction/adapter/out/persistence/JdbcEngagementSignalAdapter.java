package com.eypasoft.euframe.engagement.interaction.adapter.out.persistence;

import com.eypasoft.euframe.engagement.api.ArticleEngagementQuery.CoEngagement;
import com.eypasoft.euframe.engagement.api.ArticleEngagementQuery.Engagement;
import com.eypasoft.euframe.engagement.api.ArticleEngagementQuery.EngagementKind;
import com.eypasoft.euframe.engagement.interaction.application.port.out.EngagementSignalPort;
import com.eypasoft.euframe.user.api.AccountStandingSql;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;

/**
 * 互动统计的只读适配器。「互动」= 点赞或一条仍可见的评论，同一人对同一作品只算一次。
 * 共现只数真人（{@link AccountStandingSql#isPerson}）：系统占位账号「历史访客」名下是上百位老站游客的评论，
 * 当成一个人，几十部毫不相干的作品就成了「被同一个人喜欢」。
 *
 * <p>共现查询通过 {@code CROSS JOIN LATERAL ... ORDER BY created_at DESC, user_id DESC LIMIT :maxSeedEngagers}
 * 将每个种子作品的点赞与评论采样分别收敛到 {@code idx_article_reaction_article_like_recent} 与
 * {@code idx_comment_article_latest} 的有界索引扫描，并把有界种子互动者（{@code distinct_seed_users}）和涉及作品集合
 * （{@code involved}）直接下推到 {@code article_reaction} 与 {@code comment} 各自 {@code UNION} 分支内，避免跨表
 * {@code UNION} 阻止 PostgreSQL 谓词下推，使两阶段分别命中 {@code idx_article_reaction_user_created}、
 * {@code idx_comment_user_latest}、{@code uk_article_reaction_user_type} 与
 * {@code idx_comment_article_latest} 索引，查询代价随种子窗口而非历史总量增长。</p>
 */
@Repository
public class JdbcEngagementSignalAdapter implements EngagementSignalPort {

    /** 单个种子作品展开共现时采样的最近互动人数上限，防止爆款作品导致全量笛卡尔展开。 */
    static final int MAX_SEED_ENGAGERS = 500;

    static final String CO_ENGAGEMENTS_SQL = """
            WITH seeds AS (
                SELECT DISTINCT seed_id
                FROM unnest(ARRAY[:seedIds]::bigint[]) AS s(seed_id)
            ),
            raw_seed_engagers AS (
                SELECT s.seed_id, r.user_id, r.created_at AS engaged_at
                FROM seeds s
                CROSS JOIN LATERAL (
                    SELECT r.user_id, r.created_at
                    FROM interaction.article_reaction r
                    WHERE r.article_id = s.seed_id
                      AND r.reaction_type = 'LIKE'
                      AND r.user_id <> :viewerId
                      AND %s
                    ORDER BY r.created_at DESC, r.user_id DESC
                    LIMIT :maxSeedEngagers
                ) r
                UNION ALL
                SELECT s.seed_id, c.user_id, c.created_at AS engaged_at
                FROM seeds s
                CROSS JOIN LATERAL (
                    SELECT c.user_id, c.created_at
                    FROM interaction.comment c
                    WHERE c.article_id = s.seed_id
                      AND c.status = 'VISIBLE'
                      AND c.user_id <> :viewerId
                      AND %s
                    ORDER BY c.created_at DESC, c.user_id DESC
                    LIMIT :maxSeedEngagers
                ) c
            ),
            dedup_seed_engagers AS (
                SELECT seed_id, user_id, max(engaged_at) AS engaged_at
                FROM raw_seed_engagers
                GROUP BY seed_id, user_id
            ),
            seed_engagers AS MATERIALIZED (
                SELECT seed_id, user_id
                FROM (
                    SELECT seed_id, user_id,
                           row_number() OVER (PARTITION BY seed_id ORDER BY engaged_at DESC, user_id DESC) AS rn
                    FROM dedup_seed_engagers
                ) ranked
                WHERE rn <= :maxSeedEngagers
            ),
            distinct_seed_users AS MATERIALIZED (
                SELECT DISTINCT user_id
                FROM seed_engagers
            ),
            user_engagements AS (
                SELECT r.user_id, r.article_id
                FROM distinct_seed_users u
                JOIN interaction.article_reaction r ON r.user_id = u.user_id
                WHERE r.reaction_type = 'LIKE'
                UNION
                SELECT c.user_id, c.article_id
                FROM distinct_seed_users u
                JOIN interaction.comment c ON c.user_id = u.user_id
                WHERE c.status = 'VISIBLE'
            ),
            co AS (
                SELECT se.seed_id, e.article_id, count(*) AS shared
                FROM seed_engagers se
                JOIN user_engagements e ON e.user_id = se.user_id AND e.article_id <> se.seed_id
                GROUP BY se.seed_id, e.article_id
            ),
            kept AS MATERIALIZED (
                SELECT co.seed_id, co.article_id, co.shared,
                       row_number() OVER (PARTITION BY co.seed_id ORDER BY co.shared DESC, co.article_id DESC) AS rn
                FROM co
            ),
            involved AS MATERIALIZED (
                SELECT seed_id AS article_id FROM kept WHERE rn <= :perSeedLimit
                UNION
                SELECT article_id FROM kept WHERE rn <= :perSeedLimit
            ),
            popularity AS (
                SELECT article_id, count(*) AS engagers
                FROM (
                    SELECT r.article_id, r.user_id
                    FROM involved i
                    JOIN interaction.article_reaction r ON r.article_id = i.article_id
                    WHERE r.reaction_type = 'LIKE' AND r.user_id <> :viewerId AND %s
                    UNION
                    SELECT c.article_id, c.user_id
                    FROM involved i
                    JOIN interaction.comment c ON c.article_id = i.article_id
                    WHERE c.status = 'VISIBLE' AND c.user_id <> :viewerId AND %s
                ) involved_engagements
                GROUP BY article_id
            )
            SELECT k.seed_id, k.article_id, k.shared, ps.engagers AS seed_engagers, pa.engagers AS article_engagers
            FROM kept k
            JOIN popularity ps ON ps.article_id = k.seed_id
            JOIN popularity pa ON pa.article_id = k.article_id
            WHERE k.rn <= :perSeedLimit
            ORDER BY k.seed_id, k.rn
            """.formatted(
            AccountStandingSql.isPerson("r.user_id"),
            AccountStandingSql.isPerson("c.user_id"),
            AccountStandingSql.isPerson("r.user_id"),
            AccountStandingSql.isPerson("c.user_id"));

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcEngagementSignalAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 两路各自沿 (user_id, created_at DESC) 的索引取最近 limit 条，合并后再截断。 */
    @Override
    public List<Engagement> findRecentEngagements(long userId, int limit) {
        return jdbc.query("""
                SELECT article_id, kind, engaged_at FROM (
                    (SELECT article_id, 'LIKE' AS kind, created_at AS engaged_at
                     FROM interaction.article_reaction
                     WHERE user_id = :userId AND reaction_type = 'LIKE'
                     ORDER BY created_at DESC, id DESC
                     LIMIT :limit)
                    UNION ALL
                    (SELECT article_id, 'COMMENT', max(created_at)
                     FROM interaction.comment
                     WHERE user_id = :userId AND status = 'VISIBLE'
                     GROUP BY article_id
                     ORDER BY max(created_at) DESC
                     LIMIT :limit)
                ) engaged
                ORDER BY engaged_at DESC, article_id DESC
                LIMIT :limit
                """, new MapSqlParameterSource("userId", userId).addValue("limit", limit),
                (rs, rowNumber) -> new Engagement(
                        rs.getLong("article_id"),
                        EngagementKind.valueOf(rs.getString("kind")),
                        rs.getObject("engaged_at", OffsetDateTime.class).toInstant()));
    }

    @Override
    public List<CoEngagement> findCoEngagements(Collection<Long> seedArticleIds, long viewerId, int perSeedLimit) {
        if (seedArticleIds == null || seedArticleIds.isEmpty() || perSeedLimit <= 0) return List.of();
        return jdbc.query(CO_ENGAGEMENTS_SQL,
                new MapSqlParameterSource("seedIds", seedArticleIds)
                        .addValue("viewerId", viewerId)
                        .addValue("perSeedLimit", perSeedLimit)
                        .addValue("maxSeedEngagers", MAX_SEED_ENGAGERS),
                (rs, rowNumber) -> new CoEngagement(
                        rs.getLong("seed_id"), rs.getLong("article_id"), rs.getInt("shared"),
                        rs.getInt("seed_engagers"), rs.getInt("article_engagers")));
    }
}
