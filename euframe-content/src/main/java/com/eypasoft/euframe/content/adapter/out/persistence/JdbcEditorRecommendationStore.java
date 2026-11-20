package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.application.port.out.EditorRecommendationStore;
import com.eypasoft.euframe.content.application.query.EditorRecommendationView;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import java.util.Map;
import java.util.Optional;

@Repository
public class JdbcEditorRecommendationStore implements EditorRecommendationStore {
    private final NamedParameterJdbcTemplate jdbc;

    public JdbcEditorRecommendationStore(NamedParameterJdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override
    public Optional<EditorRecommendationView> find(long articleId) {
        return jdbc.query("""
                SELECT id, COALESCE(editor_recommendation, '') AS text, version
                FROM content.article WHERE id = :id AND deleted_at IS NULL
                """, Map.of("id", articleId), (rs, index) -> new EditorRecommendationView(
                Long.toString(rs.getLong("id")), rs.getString("text"), rs.getLong("version"))).stream().findFirst();
    }

    @Override
    public int update(long articleId, String text, long expectedVersion, long editorId) {
        return jdbc.update("""
                UPDATE content.article
                SET editor_recommendation = NULLIF(:text, ''), editor_recommendation_by = :editorId,
                    editor_recommendation_at = CURRENT_TIMESTAMP, updated_at = CURRENT_TIMESTAMP,
                    version = version + 1
                WHERE id = :id AND deleted_at IS NULL AND version = :version
                """, new MapSqlParameterSource().addValue("id", articleId).addValue("text", text)
                .addValue("editorId", editorId).addValue("version", expectedVersion));
    }
}
