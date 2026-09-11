package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.application.port.in.GetArticleActionPolicyUseCase;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.Map;

@Component
public class JdbcArticleActionPolicyQuery implements GetArticleActionPolicyUseCase {
    private final NamedParameterJdbcTemplate jdbc;

    public JdbcArticleActionPolicyQuery(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean isPubliclyActionable(long articleId) {
        if (articleId <= 0) return false;
        Boolean allowed = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM content.article
                    WHERE id = :articleId
                      AND status = 'PUBLISHED'
                      AND visibility IN ('PUBLIC', 'UNLISTED')
                      AND deleted_at IS NULL
                )
                """, Map.of("articleId", articleId), Boolean.class);
        return Boolean.TRUE.equals(allowed);
    }
}
