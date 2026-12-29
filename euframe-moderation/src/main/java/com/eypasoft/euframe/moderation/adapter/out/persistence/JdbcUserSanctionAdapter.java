package com.eypasoft.euframe.moderation.adapter.out.persistence;

import com.eypasoft.euframe.moderation.application.port.out.UserSanctionPersistencePort;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public class JdbcUserSanctionAdapter implements UserSanctionPersistencePort {

    /** 生效条件在一处定义，读判定与撤销共用，避免两边写法漂移。 */
    private static final String ACTIVE_PREDICATE =
            "revoked_at IS NULL AND (expires_at IS NULL OR expires_at > CURRENT_TIMESTAMP)";

    private static final String COLUMNS = """
            id, user_id, type, reason, issued_by, starts_at, expires_at, revoked_at,
            (revoked_at IS NULL AND (expires_at IS NULL OR expires_at > CURRENT_TIMESTAMP)) AS active
            """;

    private static final RowMapper<SanctionRow> ROW_MAPPER = (rs, rowNumber) -> new SanctionRow(
            rs.getLong("id"),
            rs.getLong("user_id"),
            rs.getString("type"),
            rs.getString("reason"),
            rs.getLong("issued_by"),
            instant(rs, "starts_at"),
            instant(rs, "expires_at"),
            instant(rs, "revoked_at"),
            rs.getBoolean("active")
    );

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcUserSanctionAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<SanctionRow> findActive(long userId) {
        return jdbc.query("""
                SELECT %s FROM moderation.user_sanction
                WHERE user_id = :userId AND %s
                ORDER BY id DESC LIMIT 1
                """.formatted(COLUMNS, ACTIVE_PREDICATE),
                Map.of("userId", userId), ROW_MAPPER).stream().findFirst();
    }

    @Override
    public Optional<SanctionRow> findById(long sanctionId) {
        return jdbc.query("""
                SELECT %s FROM moderation.user_sanction
                WHERE id = :id
                """.formatted(COLUMNS),
                Map.of("id", sanctionId), ROW_MAPPER).stream().findFirst();
    }

    @Override
    public Map<Long, SanctionRow> findByIds(java.util.Collection<Long> sanctionIds) {
        if (sanctionIds.isEmpty()) return Map.of();
        var result = new java.util.HashMap<Long, SanctionRow>();
        for (SanctionRow row : jdbc.query("""
                SELECT %s FROM moderation.user_sanction
                WHERE id IN (:ids)
                """.formatted(COLUMNS), Map.of("ids", sanctionIds), ROW_MAPPER)) {
            result.put(row.id(), row);
        }
        return Map.copyOf(result);
    }

    @Override
    public java.util.Set<Long> findActiveUserIds(java.util.Collection<Long> userIds) {
        if (userIds.isEmpty()) return java.util.Set.of();
        return java.util.Set.copyOf(jdbc.queryForList("SELECT DISTINCT user_id FROM moderation.user_sanction WHERE user_id IN (:ids) AND "
                + ACTIVE_PREDICATE, Map.of("ids", userIds), Long.class));
    }

    @Override
    public void lockUser(long userId) {
        jdbc.queryForObject("SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(:key, 0))",
                Map.of("key", "euframe:sanction:" + userId), Integer.class);
    }

    @Override
    public Map<Long, Subject> lockSubjects(long userId, long operatorId) {
        return jdbc.query("""
                SELECT id,role,status FROM identity.user_account WHERE id IN (:target,:operator)
                ORDER BY id FOR SHARE
                """, Map.of("target", userId, "operator", operatorId), rows -> {
            var subjects = new java.util.HashMap<Long, Subject>();
            while (rows.next()) subjects.put(rows.getLong(1), new Subject(rows.getString(2), rows.getInt(3) == 1));
            return Map.copyOf(subjects);
        });
    }

    @Override
    public SanctionRow insertMute(long userId, long issuedBy, Instant expiresAt, String reason) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("userId", userId)
                .addValue("issuedBy", issuedBy)
                .addValue("expiresAt", expiresAt == null ? null : OffsetDateTime.ofInstant(expiresAt, java.time.ZoneOffset.UTC))
                .addValue("reason", reason == null ? "" : reason);
        return jdbc.query("""
                INSERT INTO moderation.user_sanction (user_id, type, reason, issued_by, expires_at)
                VALUES (:userId, 'MUTE', :reason, :issuedBy, :expiresAt)
                RETURNING %s
                """.formatted(COLUMNS), params, ROW_MAPPER).getFirst();
    }

    @Override
    public int revokeActive(long userId, long revokedBy) {
        return jdbc.update("""
                UPDATE moderation.user_sanction
                SET revoked_at = CURRENT_TIMESTAMP, revoked_by = :revokedBy
                WHERE user_id = :userId AND %s
                """.formatted(ACTIVE_PREDICATE),
                Map.of("userId", userId, "revokedBy", revokedBy));
    }

    @Override
    public int revokeByIdIfActive(long sanctionId, long revokedBy) {
        return jdbc.update("""
                UPDATE moderation.user_sanction
                SET revoked_at = CURRENT_TIMESTAMP, revoked_by = :revokedBy
                WHERE id = :id AND %s
                """.formatted(ACTIVE_PREDICATE),
                Map.of("id", sanctionId, "revokedBy", revokedBy));
    }

    @Override
    public List<SanctionRow> history(long userId, int limit) {
        return jdbc.query("""
                SELECT %s FROM moderation.user_sanction
                WHERE user_id = :userId ORDER BY created_at DESC, id DESC LIMIT :limit
                """.formatted(COLUMNS),
                Map.of("userId", userId, "limit", limit), ROW_MAPPER);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
