package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.application.port.out.ArticleAccessReader;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.domain.model.ArticleVisibility;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Map;
import java.util.Optional;

@Repository
public class JdbcArticleAccessReader implements ArticleAccessReader {
    private final NamedParameterJdbcTemplate jdbc;

    public JdbcArticleAccessReader(NamedParameterJdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override
    public Optional<Subject> findPublished(long articleId) {
        return Optional.ofNullable(findPublished(java.util.List.of(articleId)).get(articleId));
    }

    @Override
    public Map<Long, Subject> findPublished(java.util.Collection<Long> articleIds) {
        if (articleIds.isEmpty()) return Map.of();
        Map<Long, Subject> result = new java.util.HashMap<>();
        jdbc.query("""
                SELECT a.id, a.author_id, a.article_type, a.visibility, a.content_rating
                FROM content.article a WHERE a.id IN (:ids) AND %s
                """.formatted(ContentVisibilitySql.PUBLISHED), Map.of("ids", articleIds), rs -> {
            while (rs.next()) result.put(rs.getLong("id"), new Subject(rs.getLong("author_id"),
                    ArticleType.valueOf(rs.getString("article_type")), ArticleVisibility.valueOf(rs.getString("visibility")),
                    ContentRating.valueOf(rs.getString("content_rating"))));
            return null;
        });
        return Map.copyOf(result);
    }
}
