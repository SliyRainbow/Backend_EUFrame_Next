-- Materialized trending scores for bounded index-scan trending feeds, curated hero backfills,
-- and recommendation recall. Kept in a dedicated table so scheduled refreshes never touch
-- content.article or content.article_stat (avoiding cache revision and search outbox triggers).
CREATE TABLE content.article_trending_score (
    article_id                bigint PRIMARY KEY REFERENCES content.article(id) ON DELETE CASCADE,
    recent_trending_score     double precision NOT NULL DEFAULT 0,
    historical_trending_score double precision NOT NULL DEFAULT 0,
    has_recent_views          boolean NOT NULL DEFAULT FALSE,
    ranking_day               date NOT NULL,
    updated_at                timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_article_trending_score_recent
    ON content.article_trending_score (recent_trending_score DESC, article_id DESC);

CREATE INDEX idx_article_trending_score_historical
    ON content.article_trending_score (historical_trending_score DESC, article_id DESC);

CREATE INDEX idx_article_trending_score_has_recent
    ON content.article_trending_score (article_id)
    WHERE has_recent_views = TRUE;

COMMENT ON TABLE content.article_trending_score IS
    '物化的作品热度投影表：由定时任务批量刷新，供热度排序、精选补齐与推荐召回走索引 top-N 扫描。';

-- Backfill any existing articles so trending queries work immediately after migration.
WITH params AS (
    SELECT (CURRENT_TIMESTAMP AT TIME ZONE 'Asia/Shanghai')::date AS ranking_day,
           (ln(2::float8) / (90 * 86400.0)) AS decay_per_second
),
recent_views AS (
    SELECT v.article_id,
           sum(v.view_count * power(0.5, (p.ranking_day - v.viewed_on)::float8 / 7)) AS views
    FROM content.article_view_daily v
    CROSS JOIN params p
    WHERE v.viewed_on BETWEEN p.ranking_day - 29 AND p.ranking_day
    GROUP BY v.article_id
)
INSERT INTO content.article_trending_score (
    article_id, recent_trending_score, historical_trending_score,
    has_recent_views, ranking_day, updated_at
)
SELECT a.id,
       ln(1 + COALESCE(rv.views, 0)::float8)
           + 0.2 * ln((1 + (COALESCE(s.view_count, 0) + 5 * COALESCE(s.like_count, 0)
               + 3 * COALESCE(s.comment_count, 0) + 10 * COALESCE(s.favorite_count, 0)))::float8)
           / (1 + ln((1 + (COALESCE(s.view_count, 0) + 5 * COALESCE(s.like_count, 0)
               + 3 * COALESCE(s.comment_count, 0) + 10 * COALESCE(s.favorite_count, 0)))::float8)),
       COALESCE(
           ln((1 + (COALESCE(s.view_count, 0) + 5 * COALESCE(s.like_count, 0)
               + 3 * COALESCE(s.comment_count, 0) + 10 * COALESCE(s.favorite_count, 0)))::float8)
           + p.decay_per_second * extract(epoch FROM a.published_at)::float8,
           0::float8
       ),
       COALESCE(rv.views, 0) > 0,
       p.ranking_day,
       CURRENT_TIMESTAMP
FROM content.article a
CROSS JOIN params p
LEFT JOIN content.article_stat s ON s.article_id = a.id
LEFT JOIN recent_views rv ON rv.article_id = a.id
ON CONFLICT (article_id) DO NOTHING;
