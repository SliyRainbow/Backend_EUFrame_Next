package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.application.port.out.ArticleTaxonomyReader;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Map;

@Repository
public class JdbcArticleTaxonomyReader implements ArticleTaxonomyReader {

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcArticleTaxonomyReader(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Assignment> assignmentsOf(long articleId) {
        if (articleId <= 0) return List.of();
        return jdbc.query("""
                SELECT at.term_id, tm.term_key, tm.name_zh AS term_name_zh, tm.name_en AS term_name_en, at.position
                FROM content.article_taxonomy at
                JOIN content.taxonomy_term tm ON tm.id = at.term_id
                WHERE at.article_id = :articleId
                ORDER BY at.position, at.term_id
                """, Map.of("articleId", articleId), (rs, rowNumber) -> new Assignment(
                rs.getLong("term_id"),
                rs.getString("term_key"),
                rs.getString("term_name_zh"),
                rs.getString("term_name_en"),
                rs.getInt("position")
        ));
    }
}
