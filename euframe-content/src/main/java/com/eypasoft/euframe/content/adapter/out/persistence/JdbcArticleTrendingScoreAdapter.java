package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.application.port.out.ArticleTrendingScorePort;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;

/**
 * 按 {@code article_id} 键集分批重算并 upsert {@code content.article_trending_score}。
 *
 * <p>每批在独立的短语句中完成，避免长事务持锁或阻塞在线读写连接；
 * 只写 {@code content.article_trending_score}，不触碰 {@code content.article} 与 {@code content.article_stat}，
 * 从而不触发缓存版本递增与搜索脏队列。</p>
 */
@Repository
public class JdbcArticleTrendingScoreAdapter implements ArticleTrendingScorePort {

    public static final int DEFAULT_BATCH_SIZE = 5_000;

    private static final String REFRESH_BATCH_SQL = """
            WITH batch AS (
                SELECT a.id, a.published_at
                FROM content.article a
                WHERE a.id > :afterId
                ORDER BY a.id ASC
                LIMIT :batchSize
            ),
            recent_views AS (
                SELECT v.article_id,
                       sum(v.view_count * power(0.5, (:rankingDay - v.viewed_on)::float8 / 7)) AS views
                FROM content.article_view_daily v
                JOIN batch b ON b.id = v.article_id
                WHERE v.viewed_on BETWEEN :rankingDay - 29 AND :rankingDay
                GROUP BY v.article_id
            ),
            upserted AS (
                INSERT INTO content.article_trending_score (
                    article_id, recent_trending_score, historical_trending_score,
                    has_recent_views, ranking_day, updated_at
                )
                SELECT b.id,
                       """ + ContentEngagementSql.RECENT_TRENDING_SCORE + """
                       ,
                       """ + ContentEngagementSql.HISTORICAL_TRENDING_SCORE + """
                       ,
                       COALESCE(rv.views, 0) > 0,
                       :rankingDay,
                       CURRENT_TIMESTAMP
                FROM batch b
                LEFT JOIN content.article_stat s ON s.article_id = b.id
                LEFT JOIN recent_views rv ON rv.article_id = b.id
                ON CONFLICT (article_id) DO UPDATE SET
                    recent_trending_score = EXCLUDED.recent_trending_score,
                    historical_trending_score = EXCLUDED.historical_trending_score,
                    has_recent_views = EXCLUDED.has_recent_views,
                    ranking_day = EXCLUDED.ranking_day,
                    updated_at = EXCLUDED.updated_at
                WHERE content.article_trending_score.recent_trending_score IS DISTINCT FROM EXCLUDED.recent_trending_score
                   OR content.article_trending_score.historical_trending_score IS DISTINCT FROM EXCLUDED.historical_trending_score
                   OR content.article_trending_score.has_recent_views IS DISTINCT FROM EXCLUDED.has_recent_views
                   OR content.article_trending_score.ranking_day IS DISTINCT FROM EXCLUDED.ranking_day
                RETURNING article_id
            )
            SELECT COALESCE(MAX(id), 0) AS last_id, COUNT(*) AS batch_count
            FROM batch
            """;

    private final NamedParameterJdbcTemplate jdbc;
    private final int batchSize;

    @Autowired
    public JdbcArticleTrendingScoreAdapter(NamedParameterJdbcTemplate jdbc) {
        this(jdbc, DEFAULT_BATCH_SIZE);
    }

    JdbcArticleTrendingScoreAdapter(NamedParameterJdbcTemplate jdbc, int batchSize) {
        if (batchSize <= 0) {
            throw new IllegalArgumentException("batchSize must be positive");
        }
        this.jdbc = jdbc;
        this.batchSize = batchSize;
    }

    @Override
    public int refreshAll(LocalDate rankingDay) {
        long afterId = 0L;
        int totalProcessed = 0;
        while (true) {
            MapSqlParameterSource params = new MapSqlParameterSource()
                    .addValue("afterId", afterId)
                    .addValue("batchSize", batchSize)
                    .addValue("rankingDay", rankingDay)
                    .addValue("decayPerSecond", ContentEngagementSql.DECAY_PER_SECOND);
            BatchResult result = jdbc.queryForObject(REFRESH_BATCH_SQL, params,
                    (rs, rowNum) -> new BatchResult(rs.getLong("last_id"), rs.getInt("batch_count")));
            if (result == null || result.count() == 0) {
                break;
            }
            totalProcessed += result.count();
            afterId = result.lastId();
            if (result.count() < batchSize) {
                break;
            }
        }
        return totalProcessed;
    }

    private record BatchResult(long lastId, int count) { }
}
