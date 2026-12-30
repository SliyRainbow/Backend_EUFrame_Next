package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.application.port.out.ContentMetricsReader;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Map;

@Repository
public class JdbcContentMetricsReader implements ContentMetricsReader {
    private final NamedParameterJdbcTemplate jdbc;

    public JdbcContentMetricsReader(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public UserMetrics getUserMetrics(long userId) {
        return getUserMetrics(userId, true);
    }

    @Override
    public UserMetrics getUserMetrics(long userId, boolean includeFavorites) {
        String favoriteExpr = includeFavorites
                ? """
                  (SELECT COUNT(DISTINCT item.article_id)
                   FROM collection.user_collection c
                   JOIN collection.collection_article item ON item.collection_id = c.id
                   WHERE c.owner_id = :userId)"""
                : "0::bigint";
        Map<String, Object> metrics = jdbc.queryForMap("""
                SELECT
                    article_metrics.video_count,
                    article_metrics.music_count,
                    article_metrics.gallery_count,
                    article_metrics.game_count,
                    article_metrics.literature_count,
                    article_metrics.received_like_count,
                    %s AS favorite_count,
                    (SELECT COUNT(*)
                     FROM interaction.comment
                     WHERE user_id = :userId AND status <> 'DELETED') AS comment_count
                FROM (
                    SELECT
                        COUNT(*) FILTER (WHERE a.article_type = 'VIDEO') AS video_count,
                        COUNT(*) FILTER (WHERE a.article_type = 'MUSIC') AS music_count,
                        COUNT(*) FILTER (WHERE a.article_type = 'GALLERY') AS gallery_count,
                        COUNT(*) FILTER (WHERE a.article_type = 'GAME') AS game_count,
                        COUNT(*) FILTER (WHERE a.article_type = 'LITERATURE') AS literature_count,
                        COALESCE(SUM(s.like_count), 0) AS received_like_count
                    FROM content.article a
                    LEFT JOIN content.article_stat s ON s.article_id = a.id
                    WHERE a.author_id = :userId AND %s
                ) article_metrics
                """.formatted(favoriteExpr, ContentVisibilitySql.PUBLIC), Map.of("userId", userId));
        return new UserMetrics(
                number(metrics, "video_count"), number(metrics, "music_count"),
                number(metrics, "gallery_count"), number(metrics, "game_count"),
                number(metrics, "literature_count"), number(metrics, "received_like_count"),
                number(metrics, "favorite_count"),
                number(metrics, "comment_count")
        );
    }

    private static long number(Map<String, Object> values, String key) {
        Object value = values.get(key);
        return value instanceof Number number ? number.longValue() : 0L;
    }
}
