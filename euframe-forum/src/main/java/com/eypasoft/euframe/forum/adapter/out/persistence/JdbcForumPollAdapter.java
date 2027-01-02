package com.eypasoft.euframe.forum.adapter.out.persistence;

import com.eypasoft.euframe.common.utils.JdbcValues;
import com.eypasoft.euframe.forum.application.port.out.ForumPollPersistencePort;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Repository
public class JdbcForumPollAdapter implements ForumPollPersistencePort {
    private final NamedParameterJdbcTemplate jdbc;

    public JdbcForumPollAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<PollRecord> findByTopicId(long topicId) {
        List<PollRecord> polls = new ArrayList<>(1);
        List<PollOptionRecord> options = new ArrayList<>();
        jdbc.query("""
                SELECT p.id, p.topic_id, p.kind, p.end_at, p.voter_count,
                       o.id AS option_id, o.label, o.vote_count
                FROM forum.poll p
                JOIN forum.poll_option o ON o.poll_id = p.id
                WHERE p.topic_id = :topicId
                ORDER BY o.sort, o.id
                """, Map.of("topicId", topicId), rs -> {
            if (polls.isEmpty()) {
                polls.add(new PollRecord(
                        rs.getLong("id"),
                        rs.getLong("topic_id"),
                        rs.getString("kind"),
                        JdbcValues.timestampInstant(rs, "end_at"),
                        rs.getLong("voter_count"),
                        options
                ));
            }
            options.add(new PollOptionRecord(rs.getLong("option_id"), rs.getString("label"), rs.getLong("vote_count")));
        });
        if (polls.isEmpty()) return Optional.empty();
        PollRecord head = polls.getFirst();
        return Optional.of(new PollRecord(head.id(), head.topicId(), head.kind(), head.endAt(),
                head.voterCount(), List.copyOf(options)));
    }

    @Override
    public Set<Long> findVotedOptionIds(long pollId, long userId) {
        return new HashSet<>(jdbc.queryForList("""
                SELECT option_id FROM forum.poll_vote WHERE poll_id = :pollId AND user_id = :userId
                """, Map.of("pollId", pollId, "userId", userId), Long.class));
    }

    @Override
    @Transactional
    public long insertPoll(long topicId, String kind, Instant endAt, List<String> optionLabels) {
        Long pollId = jdbc.queryForObject("""
                INSERT INTO forum.poll (topic_id, kind, end_at)
                VALUES (:topicId, :kind, :endAt)
                RETURNING id
                """, new MapSqlParameterSource()
                .addValue("topicId", topicId)
                .addValue("kind", kind)
                .addValue("endAt", endAt == null ? null : Timestamp.from(endAt)), Long.class);
        if (pollId != null && optionLabels != null && !optionLabels.isEmpty()) {
            jdbc.update("""
                    INSERT INTO forum.poll_option (poll_id, label, sort)
                    SELECT :pollId, opt.label, (opt.ord - 1)::integer
                    FROM unnest(:labels) WITH ORDINALITY AS opt(label, ord)
                    """, new MapSqlParameterSource()
                    .addValue("pollId", pollId)
                    .addValue("labels", new SqlArrayValue("text", optionLabels.toArray())));
        }
        return pollId == null ? 0 : pollId;
    }

    @Override
    @Transactional
    public void deleteByTopicId(long topicId) {
        jdbc.update("""
                DELETE FROM forum.poll_vote
                WHERE poll_id IN (SELECT id FROM forum.poll WHERE topic_id = :topicId)
                """, Map.of("topicId", topicId));
        jdbc.update("""
                DELETE FROM forum.poll_option
                WHERE poll_id IN (SELECT id FROM forum.poll WHERE topic_id = :topicId)
                """, Map.of("topicId", topicId));
        jdbc.update("DELETE FROM forum.poll WHERE topic_id = :topicId", Map.of("topicId", topicId));
    }

    @Override
    @Transactional
    public void vote(long pollId, long userId, List<Long> optionIds) {
        jdbc.update("""
                INSERT INTO forum.poll_vote (poll_id, option_id, user_id)
                SELECT :pollId, id, :userId FROM forum.poll_option
                WHERE poll_id = :pollId AND id IN (:optionIds)
                """, Map.of("pollId", pollId, "userId", userId, "optionIds", optionIds));
        jdbc.update("""
                UPDATE forum.poll_option SET vote_count = vote_count + 1
                WHERE poll_id = :pollId AND id IN (:optionIds)
                """, Map.of("pollId", pollId, "optionIds", optionIds));
        jdbc.update("""
                UPDATE forum.poll SET voter_count = voter_count + 1 WHERE id = :pollId
                """, Map.of("pollId", pollId));
    }
}
