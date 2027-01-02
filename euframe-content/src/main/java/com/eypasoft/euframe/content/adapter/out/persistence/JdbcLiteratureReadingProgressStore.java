package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.common.utils.JdbcValues;
import com.eypasoft.euframe.content.application.port.out.LiteratureReadingProgressStore;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Optional;

/**
 * 文学作品阅读进度 JDBC 仓储：利用 PostgreSQL ON CONFLICT 条件更新实现无竞态 last-write-wins。
 */
@Repository
public class JdbcLiteratureReadingProgressStore implements LiteratureReadingProgressStore {

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcLiteratureReadingProgressStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<StoredProgress> find(long userId, long articleId) {
        return jdbc.query("""
                SELECT user_id, article_id, chapter_id, scroll_ratio, updated_at
                FROM content.literature_reading_progress
                WHERE user_id = :userId AND article_id = :articleId
                """, Map.of("userId", userId, "articleId", articleId), this::mapRow).stream().findFirst();
    }

    @Override
    public StoredProgress upsertLastWriteWins(long userId, long articleId, long chapterId, double scrollRatio, Instant updatedAt) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("userId", userId)
                .addValue("articleId", articleId)
                .addValue("chapterId", chapterId)
                .addValue("scrollRatio", scrollRatio)
                .addValue("updatedAt", JdbcValues.utcOffset(updatedAt));

        jdbc.update("""
                INSERT INTO content.literature_reading_progress
                    (user_id, article_id, chapter_id, scroll_ratio, updated_at)
                VALUES (:userId, :articleId, :chapterId, :scrollRatio, :updatedAt)
                ON CONFLICT (user_id, article_id) DO UPDATE
                    SET chapter_id   = EXCLUDED.chapter_id,
                        scroll_ratio = EXCLUDED.scroll_ratio,
                        updated_at   = EXCLUDED.updated_at
                    WHERE content.literature_reading_progress.updated_at <= EXCLUDED.updated_at
                """, params);

        return find(userId, articleId)
                .orElseThrow(() -> new IllegalStateException("Reading progress row missing immediately after upsert"));
    }

    private StoredProgress mapRow(ResultSet rs, int rowNumber) throws SQLException {
        return new StoredProgress(
                rs.getLong("user_id"),
                rs.getLong("article_id"),
                rs.getLong("chapter_id"),
                rs.getDouble("scroll_ratio"),
                rs.getObject("updated_at", OffsetDateTime.class).toInstant()
        );
    }
}
