package com.eypasoft.euframe.forum.adapter.out.persistence;

import com.eypasoft.euframe.forum.application.port.out.ForumTopicScorePersistencePort;
import com.eypasoft.euframe.user.api.AccountStandingSql;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Map;

@Repository
public class JdbcForumTopicScoreAdapter implements ForumTopicScorePersistencePort {

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcForumTopicScoreAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public int findUserScore(long topicId, long userId) {
        Integer score = jdbc.query("""
                SELECT score FROM forum.topic_score WHERE topic_id = :topicId AND user_id = :userId
                """, Map.of("topicId", topicId, "userId", userId),
                rs -> rs.next() ? rs.getInt("score") : null);
        return score == null ? 0 : score;
    }

    @Override
    public void save(long topicId, long userId, int score) {
        if (score == 0) {
            jdbc.update("DELETE FROM forum.topic_score WHERE topic_id = :topicId AND user_id = :userId",
                    Map.of("topicId", topicId, "userId", userId));
            return;
        }
        jdbc.update("""
                INSERT INTO forum.topic_score (topic_id, user_id, score)
                VALUES (:topicId, :userId, :score)
                ON CONFLICT (topic_id, user_id)
                DO UPDATE SET score = EXCLUDED.score, updated_at = CURRENT_TIMESTAMP
                """, Map.of("topicId", topicId, "userId", userId, "score", score));
    }

    @Override
    public int syncTotal(long topicId) {
        Integer total = jdbc.query("""
                UPDATE forum.topic
                   SET score_total = COALESCE(
                           (SELECT SUM(score) FROM forum.topic_score s WHERE s.topic_id = forum.topic.id), 0)
                 WHERE id = :topicId
                RETURNING score_total
                """, Map.of("topicId", topicId), rs -> rs.next() ? rs.getInt("score_total") : null);
        return total == null ? 0 : total;
    }

    @Override
    public long sumByAuthor(long authorId) {
        // 只统计公开可见的帖子：草稿/待审/已删除的分数不该算进公开声誉；封禁账号的帖子不再公开，分数也不算
        Long total = jdbc.queryForObject("""
                SELECT COALESCE(SUM(t.score_total), 0) FROM forum.topic t
                 WHERE t.author_id = :authorId AND t.status = 'PUBLISHED' AND %s
                """.formatted(AccountStandingSql.inGoodStanding("t.author_id")), Map.of("authorId", authorId), Long.class);
        return total == null ? 0L : total;
    }
}
