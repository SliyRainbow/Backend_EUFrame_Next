package com.eypasoft.euframe.engagement.interaction.adapter.out.persistence;

import com.eypasoft.euframe.engagement.api.ArticleParticipationQuery;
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
                SELECT EXISTS (SELECT 1 FROM interaction.comment comment
                    WHERE comment.article_id = :articleId AND comment.user_id = :userId AND comment.status = 'VISIBLE'
                      AND (comment.parent_id IS NULL OR EXISTS (
                          SELECT 1 FROM interaction.comment root WHERE root.id = comment.parent_id AND root.status = 'VISIBLE')))
                """, Map.of("articleId", articleId, "userId", userId), Boolean.class));
    }
}
