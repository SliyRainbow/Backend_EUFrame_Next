package com.eypasoft.euframe.recommendation.history.adapter.out.persistence;

import com.eypasoft.euframe.common.utils.SqlLikePatterns;
import com.eypasoft.euframe.content.api.model.ArticleType;
import com.eypasoft.euframe.recommendation.history.application.port.in.CoViewQuery.CoView;
import com.eypasoft.euframe.recommendation.history.application.port.out.ViewHistoryPort;
import com.eypasoft.euframe.recommendation.history.domain.HistoryPosition;
import com.eypasoft.euframe.recommendation.history.domain.ViewedArticle;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;

/** 读取一律沿 idx_view_history_user_recent (user_id, last_viewed_at DESC, article_id DESC)。 */
@Repository
public class JdbcViewHistoryAdapter implements ViewHistoryPort {
    private final NamedParameterJdbcTemplate jdbc;

    public JdbcViewHistoryAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 一条语句原子完成「新建或刷新」：并发的两次上报不会插出两行，也不会把打开天数多算一天。
     * 取 GREATEST：多实例时钟有偏差、或上报乱序到达时，最近浏览时间不会倒退。
     */
    @Override
    public void upsert(long userId, long articleId, Instant viewedAt, Instant startOfToday) {
        jdbc.update("""
                INSERT INTO recommendation.view_history (user_id, article_id, last_viewed_at)
                VALUES (:userId, :articleId, :viewedAt)
                ON CONFLICT (user_id, article_id) DO UPDATE
                SET view_days = recommendation.view_history.view_days
                        + CASE WHEN recommendation.view_history.last_viewed_at < :startOfToday THEN 1 ELSE 0 END,
                    last_viewed_at = GREATEST(recommendation.view_history.last_viewed_at, EXCLUDED.last_viewed_at)
                """, new MapSqlParameterSource("userId", userId)
                .addValue("articleId", articleId)
                .addValue("viewedAt", utc(viewedAt))
                .addValue("startOfToday", utc(startOfToday)));
    }

    @Override
    public List<ViewedArticle> findRecent(long userId, HistoryPosition after, int limit,
                                          ArticleType type, String keyword) {
        String normalizedKeyword = keyword == null ? null : keyword.trim();
        if (normalizedKeyword != null && normalizedKeyword.isEmpty()) normalizedKeyword = null;
        boolean joinArticle = type != null || normalizedKeyword != null;

        MapSqlParameterSource parameters = new MapSqlParameterSource("userId", userId).addValue("limit", limit);
        StringBuilder sql = new StringBuilder("""
                SELECT vh.article_id, vh.last_viewed_at, vh.view_days
                FROM recommendation.view_history vh
                """);
        if (joinArticle) {
            sql.append("JOIN content.article a ON a.id = vh.article_id\n");
        }
        sql.append("WHERE vh.user_id = :userId");
        if (after != null) {
            sql.append(" AND (vh.last_viewed_at < :afterViewedAt"
                    + " OR (vh.last_viewed_at = :afterViewedAt AND vh.article_id < :afterArticleId))");
            parameters.addValue("afterViewedAt", utc(after.viewedAt())).addValue("afterArticleId", after.articleId());
        }
        if (type != null) {
            sql.append(" AND a.article_type = :articleType");
            parameters.addValue("articleType", type.name());
        }
        if (normalizedKeyword != null) {
            sql.append(" AND a.title ILIKE :keywordPattern ESCAPE '\\'");
            parameters.addValue("keywordPattern", "%" + SqlLikePatterns.escape(normalizedKeyword) + "%");
        }
        sql.append("\nORDER BY vh.last_viewed_at DESC, vh.article_id DESC\nLIMIT :limit");

        return jdbc.query(sql.toString(), parameters,
                (rs, rowNumber) -> new ViewedArticle(
                        rs.getLong("article_id"),
                        rs.getObject("last_viewed_at", OffsetDateTime.class).toInstant(),
                        rs.getInt("view_days")));
    }

    @Override
    public boolean delete(long userId, long articleId) {
        return jdbc.update("""
                DELETE FROM recommendation.view_history WHERE user_id = :userId AND article_id = :articleId
                """, new MapSqlParameterSource("userId", userId).addValue("articleId", articleId)) > 0;
    }

    @Override
    public int deleteAll(long userId) {
        return jdbc.update("DELETE FROM recommendation.view_history WHERE user_id = :userId",
                new MapSqlParameterSource("userId", userId));
    }

    /** SKIP LOCKED：正在被上报刷新的行这一批先跳过，不和写入抢锁；它刚被刷新，本来也不该删。 */
    @Override
    public int deleteViewedBefore(Instant cutoff, int batchSize) {
        return jdbc.update("""
                WITH expired AS (
                    SELECT user_id, article_id
                    FROM recommendation.view_history
                    WHERE last_viewed_at < :cutoff
                    LIMIT :batchSize
                    FOR UPDATE SKIP LOCKED
                )
                DELETE FROM recommendation.view_history history
                USING expired
                WHERE history.user_id = expired.user_id AND history.article_id = expired.article_id
                """, new MapSqlParameterSource("cutoff", utc(cutoff)).addValue("batchSize", batchSize));
    }

    static final String CO_VIEWS_SQL = """
            WITH seed_viewers AS MATERIALIZED (
                SELECT seed.article_id AS seed_id, recent.user_id
                FROM unnest(CAST(ARRAY[:seedIds] AS bigint[])) AS seed(article_id)
                CROSS JOIN LATERAL (
                    SELECT v.user_id
                    FROM recommendation.view_history v
                    WHERE v.article_id = seed.article_id AND v.user_id <> :viewerId
                    ORDER BY v.last_viewed_at DESC, v.user_id DESC
                    LIMIT :viewersPerSeed
                ) recent
            ),
            seed_size AS (
                SELECT seed_id, count(*) AS viewers FROM seed_viewers GROUP BY seed_id
            ),
            distinct_viewers AS (
                SELECT DISTINCT user_id FROM seed_viewers
            ),
            viewer_recent AS MATERIALIZED (
                SELECT dv.user_id, recent.article_id
                FROM distinct_viewers dv
                CROSS JOIN LATERAL (
                    SELECT v.article_id
                    FROM recommendation.view_history v
                    WHERE v.user_id = dv.user_id
                    ORDER BY v.last_viewed_at DESC, v.article_id DESC
                    LIMIT :viewsPerViewer
                ) recent
            ),
            co AS (
                SELECT sv.seed_id, vr.article_id, count(*) AS shared
                FROM seed_viewers sv
                JOIN viewer_recent vr ON vr.user_id = sv.user_id AND vr.article_id <> sv.seed_id
                GROUP BY sv.seed_id, vr.article_id
            ),
            kept AS MATERIALIZED (
                SELECT seed_id, article_id, shared,
                       row_number() OVER (PARTITION BY seed_id ORDER BY shared DESC, article_id DESC) AS rn
                FROM co
            ),
            popularity AS (
                SELECT candidate.article_id, pop.viewers
                FROM (SELECT DISTINCT article_id FROM kept WHERE rn <= :perSeedLimit) candidate
                CROSS JOIN LATERAL (
                    SELECT count(*) AS viewers
                    FROM (
                        SELECT 1
                        FROM recommendation.view_history v
                        WHERE v.article_id = candidate.article_id AND v.user_id <> :viewerId
                        ORDER BY v.last_viewed_at DESC, v.user_id DESC
                        LIMIT :viewersPerSeed
                    ) recent
                ) pop
            )
            SELECT k.seed_id, k.article_id, k.shared, s.viewers AS seed_viewers, p.viewers AS article_viewers
            FROM kept k
            JOIN seed_size s ON s.seed_id = k.seed_id
            JOIN popularity p ON p.article_id = k.article_id
            WHERE k.rn <= :perSeedLimit
            ORDER BY k.seed_id, k.rn
            """;

    /**
     * 种子的看客按作品取（idx_view_history_article_recent，读够就停），各自只留最近 viewersPerSeed 人；
     * 跨种子去重后，再沿 idx_view_history_user_recent 每人最多展开最近 viewsPerViewer 部作品；
     * 候选作品的热度同样沿 idx_view_history_article_recent 最多统计最近 viewersPerSeed 位非本人看客，
     * 与种子一侧样本口径一致且扫描成本有上限。
     */
    @Override
    public List<CoView> findCoViews(Collection<Long> seedArticleIds, long viewerId,
                                    int viewersPerSeed, int viewsPerViewer, int perSeedLimit) {
        if (seedArticleIds.isEmpty() || viewersPerSeed <= 0 || viewsPerViewer <= 0 || perSeedLimit <= 0) {
            return List.of();
        }
        return jdbc.query(CO_VIEWS_SQL, new MapSqlParameterSource("seedIds", List.copyOf(seedArticleIds))
                        .addValue("viewerId", viewerId)
                        .addValue("viewersPerSeed", viewersPerSeed)
                        .addValue("viewsPerViewer", viewsPerViewer)
                        .addValue("perSeedLimit", perSeedLimit),
                (rs, rowNumber) -> new CoView(rs.getLong("seed_id"), rs.getLong("article_id"), rs.getInt("shared"),
                        rs.getInt("seed_viewers"), rs.getInt("article_viewers")));
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
