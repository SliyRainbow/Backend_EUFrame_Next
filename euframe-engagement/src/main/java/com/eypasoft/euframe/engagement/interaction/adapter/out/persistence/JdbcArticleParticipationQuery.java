package com.eypasoft.euframe.engagement.interaction.adapter.out.persistence;

import com.eypasoft.euframe.engagement.api.ArticleParticipationQuery;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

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

    @Override
    public Set<Long> commentedArticleIds(Collection<Long> articleIds, long userId) {
        if (articleIds == null || articleIds.isEmpty() || userId <= 0) return Set.of();
        List<Long> validIds = articleIds.stream()
                .filter(id -> id != null && id > 0)
                .distinct()
                .toList();
        if (validIds.isEmpty()) return Set.of();
        return Set.copyOf(jdbc.queryForList("""
                SELECT DISTINCT comment.article_id FROM interaction.comment comment
                WHERE comment.article_id IN (:articleIds) AND comment.user_id = :userId AND comment.status = 'VISIBLE'
                  AND (comment.parent_id IS NULL OR EXISTS (
                      SELECT 1 FROM interaction.comment root WHERE root.id = comment.parent_id AND root.status = 'VISIBLE'))
                """, Map.of("articleIds", validIds, "userId", userId), Long.class));
    }
}
