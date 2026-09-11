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
        Map<String, Object> article = jdbc.queryForMap("""
                SELECT
                    COUNT(*) FILTER (WHERE a.article_type = 'VIDEO') AS video_count,
                    COUNT(*) FILTER (WHERE a.article_type = 'MUSIC') AS music_count,
                    COUNT(*) FILTER (WHERE a.article_type = 'GALLERY') AS gallery_count,
                    COUNT(*) FILTER (WHERE a.article_type = 'GAME') AS game_count,
                    COUNT(*) FILTER (WHERE a.article_type = 'LITERATURE') AS literature_count,
                    COALESCE(SUM(s.like_count), 0) AS received_like_count
                FROM content.article a
                LEFT JOIN content.article_stat s ON s.article_id = a.id
                WHERE a.author_id = :userId
                  AND a.status = 'PUBLISHED'
                  AND a.deleted_at IS NULL
                """, Map.of("userId", userId));
        Long favoriteCount = jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM collection.user_collection c
                JOIN collection.collection_article item ON item.collection_id = c.id
                WHERE c.owner_id = :userId
                """, Map.of("userId", userId), Long.class);
        Long commentCount = jdbc.queryForObject("""
                SELECT COUNT(*) FROM interaction.comment
                WHERE user_id = :userId AND status <> 'DELETED'
                """, Map.of("userId", userId), Long.class);
        return new UserMetrics(
                number(article, "video_count"), number(article, "music_count"),
                number(article, "gallery_count"), number(article, "game_count"),
                number(article, "literature_count"), number(article, "received_like_count"),
                favoriteCount == null ? 0L : favoriteCount,
                commentCount == null ? 0L : commentCount
        );
    }

    private static long number(Map<String, Object> values, String key) {
        Object value = values.get(key);
        return value instanceof Number number ? number.longValue() : 0L;
    }
}
