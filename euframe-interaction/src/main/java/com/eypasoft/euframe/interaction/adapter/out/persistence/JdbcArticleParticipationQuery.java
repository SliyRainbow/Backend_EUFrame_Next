package com.eypasoft.euframe.interaction.adapter.out.persistence;

import com.eypasoft.euframe.interaction.api.ArticleParticipationQuery;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Map;

@Repository
public class JdbcArticleParticipationQuery implements ArticleParticipationQuery {
    private final NamedParameterJdbcTemplate jdbc;

    public JdbcArticleParticipationQuery(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean hasVisibleComment(long articleId, long userId) {
        if (articleId <= 0 || userId <= 0) return false;
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM interaction.comment
                    WHERE article_id = :articleId AND user_id = :userId AND status = 'VISIBLE')
                """, Map.of("articleId", articleId, "userId", userId), Boolean.class));
    }
}
