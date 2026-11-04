package com.eypasoft.euframe.recommendation.interest.adapter.out.persistence;

import com.eypasoft.euframe.recommendation.interest.application.port.out.InterestPort;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** 选项是全站几十行的小表；选的兴趣每人至多几十行，都沿主键读。 */
@Repository
public class JdbcInterestAdapter implements InterestPort {
    private final NamedParameterJdbcTemplate jdbc;

    public JdbcInterestAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Long> findOptionTagIds() {
        return jdbc.getJdbcTemplate().queryForList(
                "SELECT tag_id FROM recommendation.interest_option ORDER BY position, tag_id", Long.class);
    }

    /**
     * 先锁表再「全删全插」，要在事务里调用：两位管理员同时保存时后一个等前一个提交，结果就是后一份，
     * 不会撞主键报错，也不会两份混在一起。只挡写，读选项的人不受影响。
     */
    @Override
    public void replaceOptions(List<Long> tagIds) {
        jdbc.getJdbcTemplate().execute("LOCK TABLE recommendation.interest_option IN SHARE ROW EXCLUSIVE MODE");
        jdbc.getJdbcTemplate().update("DELETE FROM recommendation.interest_option");
        if (tagIds.isEmpty()) return;
        List<MapSqlParameterSource> rows = new ArrayList<>(tagIds.size());
        for (int position = 0; position < tagIds.size(); position++) {
            rows.add(new MapSqlParameterSource("tagId", tagIds.get(position)).addValue("position", position));
        }
        jdbc.batchUpdate("INSERT INTO recommendation.interest_option (tag_id, position) VALUES (:tagId, :position)",
                rows.toArray(MapSqlParameterSource[]::new));
    }

    @Override
    public List<Long> findDeclaredTagIds(long userId) {
        return jdbc.queryForList("""
                SELECT tag_id FROM recommendation.declared_interest
                WHERE user_id = :userId
                ORDER BY declared_at, tag_id
                """, user(userId), Long.class);
    }

    @Override
    public void replaceDeclared(long userId, Collection<Long> tagIds, Instant at) {
        if (tagIds.isEmpty()) {
            jdbc.update("DELETE FROM recommendation.declared_interest WHERE user_id = :userId", user(userId));
            return;
        }
        List<Long> ids = List.copyOf(tagIds);
        jdbc.update("""
                DELETE FROM recommendation.declared_interest
                WHERE user_id = :userId AND tag_id NOT IN (:tagIds)
                """, user(userId).addValue("tagIds", ids));
        jdbc.update("""
                INSERT INTO recommendation.declared_interest (user_id, tag_id, declared_at)
                SELECT :userId, tag_id, :at FROM unnest(CAST(ARRAY[:tagIds] AS bigint[])) AS requested(tag_id)
                ON CONFLICT (user_id, tag_id) DO NOTHING
                """, user(userId).addValue("tagIds", ids).addValue("at", utc(at)));
    }

    @Override
    public void deleteDeclared(long userId, Collection<Long> tagIds) {
        if (tagIds.isEmpty()) return;
        jdbc.update("DELETE FROM recommendation.declared_interest WHERE user_id = :userId AND tag_id IN (:tagIds)",
                user(userId).addValue("tagIds", tagIds));
    }

    @Override
    public boolean isOnboardingAnswered(long userId) {
        return !jdbc.queryForList("SELECT 1 FROM recommendation.interest_onboarding WHERE user_id = :userId",
                user(userId), Integer.class).isEmpty();
    }

    @Override
    public void markOnboardingAnswered(long userId, Instant at) {
        jdbc.update("""
                INSERT INTO recommendation.interest_onboarding (user_id, answered_at)
                VALUES (:userId, :at)
                ON CONFLICT (user_id) DO UPDATE SET answered_at = EXCLUDED.answered_at
                """, user(userId).addValue("at", utc(at)));
    }

    private static MapSqlParameterSource user(long userId) {
        return new MapSqlParameterSource("userId", userId);
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
