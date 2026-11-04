package com.eypasoft.euframe.interaction.adapter.out.persistence;

import com.eypasoft.euframe.interaction.application.port.in.ArticleEngagementQuery.CoEngagement;
import com.eypasoft.euframe.interaction.application.port.in.ArticleEngagementQuery.Engagement;
import com.eypasoft.euframe.interaction.application.port.in.ArticleEngagementQuery.EngagementKind;
import com.eypasoft.euframe.interaction.application.port.out.EngagementSignalPort;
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
 * <p>共现查询在开发库（3.2k 赞、2.4k 评论）上 30 个种子约 11ms（排除系统占位账号约多 2ms）：种子的互动者走
 * uk_article_reaction_user_type / idx_comment_article_latest 按作品取；再展开这些人的互动时，
 * 表小到全表哈希更便宜，规划器就这么选。单部作品的互动者上千以后，展开会随重度用户的互动量线性变贵，
 * 那时给种子互动者按时间取最近若干人，或改为离线算好相似度表。</p>
 */
@Repository
public class JdbcEngagementSignalAdapter implements EngagementSignalPort {

    /**
     * 可以被多处引用而不被物化：各处的过滤条件能压进 UNION 两侧，按作品或按人走索引。
     * 排除系统占位账号是对一个只有一两行的部分索引（idx_user_account_system）做反连接。
     */
    private static final String ENGAGEMENT = """
            engagement AS NOT MATERIALIZED (
                SELECT r.user_id, r.article_id FROM interaction.article_reaction r
                WHERE r.reaction_type = 'LIKE' AND %s
                UNION
                SELECT c.user_id, c.article_id FROM interaction.comment c
                WHERE c.status = 'VISIBLE' AND %s
            )""".formatted(AccountStandingSql.isPerson("r.user_id"), AccountStandingSql.isPerson("c.user_id"));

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
        return jdbc.query("WITH " + ENGAGEMENT + """
                ,
                seed_engagers AS (
                    SELECT e.article_id AS seed_id, e.user_id
                    FROM engagement e
                    WHERE e.article_id IN (:seedIds) AND e.user_id <> :viewerId
                ),
                co AS (
                    SELECT se.seed_id, e.article_id, count(*) AS shared
                    FROM seed_engagers se
                    JOIN engagement e ON e.user_id = se.user_id AND e.article_id <> se.seed_id
                    GROUP BY se.seed_id, e.article_id
                ),
                kept AS MATERIALIZED (
                    SELECT co.seed_id, co.article_id, co.shared,
                           row_number() OVER (PARTITION BY co.seed_id ORDER BY co.shared DESC, co.article_id DESC) AS rn
                    FROM co
                ),
                involved AS (
                    SELECT seed_id AS article_id FROM kept WHERE rn <= :perSeedLimit
                    UNION
                    SELECT article_id FROM kept WHERE rn <= :perSeedLimit
                ),
                popularity AS (
                    SELECT e.article_id, count(*) AS engagers
                    FROM engagement e
                    JOIN involved i ON i.article_id = e.article_id
                    WHERE e.user_id <> :viewerId
                    GROUP BY e.article_id
                )
                SELECT k.seed_id, k.article_id, k.shared, ps.engagers AS seed_engagers, pa.engagers AS article_engagers
                FROM kept k
                JOIN popularity ps ON ps.article_id = k.seed_id
                JOIN popularity pa ON pa.article_id = k.article_id
                WHERE k.rn <= :perSeedLimit
                ORDER BY k.seed_id, k.rn
                """, new MapSqlParameterSource("seedIds", seedArticleIds)
                        .addValue("viewerId", viewerId)
                        .addValue("perSeedLimit", perSeedLimit),
                (rs, rowNumber) -> new CoEngagement(
                        rs.getLong("seed_id"), rs.getLong("article_id"), rs.getInt("shared"),
                        rs.getInt("seed_engagers"), rs.getInt("article_engagers")));
    }
}
