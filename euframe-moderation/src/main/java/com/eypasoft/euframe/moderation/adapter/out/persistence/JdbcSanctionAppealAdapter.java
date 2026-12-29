package com.eypasoft.euframe.moderation.adapter.out.persistence;

import com.eypasoft.euframe.moderation.application.port.out.SanctionAppealPersistencePort;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public class JdbcSanctionAppealAdapter implements SanctionAppealPersistencePort {

    private static final String COLUMNS = """
            id, sanction_id, user_id, reason, status, reviewed_by, review_note, reviewed_at, created_at
            """;

    private static final RowMapper<AppealRow> ROW_MAPPER = JdbcSanctionAppealAdapter::mapRow;

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcSanctionAppealAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<AppealRow> insertPending(long sanctionId, long userId, String reason) {
        return jdbc.query("""
                INSERT INTO moderation.sanction_appeal (sanction_id, user_id, reason, status)
                VALUES (:sanctionId, :userId, :reason, 'PENDING')
                ON CONFLICT (sanction_id) WHERE status = 'PENDING' DO NOTHING
                RETURNING %s
                """.formatted(COLUMNS),
                Map.of("sanctionId", sanctionId, "userId", userId, "reason", reason),
                ROW_MAPPER).stream().findFirst();
    }

    @Override
    public Optional<AppealRow> findById(long appealId) {
        return jdbc.query("SELECT %s FROM moderation.sanction_appeal WHERE id = :id".formatted(COLUMNS),
                Map.of("id", appealId), ROW_MAPPER).stream().findFirst();
    }

    @Override
    public Map<Long, AppealRow> findLatestBySanctionIds(Collection<Long> sanctionIds) {
        if (sanctionIds.isEmpty()) return Map.of();
        Map<Long, AppealRow> latest = new HashMap<>();
        jdbc.query("""
                SELECT DISTINCT ON (sanction_id) %s
                FROM moderation.sanction_appeal
                WHERE sanction_id IN (:ids)
                ORDER BY sanction_id, id DESC
                """.formatted(COLUMNS), Map.of("ids", sanctionIds), ROW_MAPPER)
                .forEach(row -> latest.put(row.sanctionId(), row));
        return Map.copyOf(latest);
    }

    @Override
    public List<AppealRow> page(String status, long offset, int limit) {
        StringBuilder sql = new StringBuilder("SELECT ").append(COLUMNS).append(" FROM moderation.sanction_appeal");
        MapSqlParameterSource params = new MapSqlParameterSource();
        if (status != null) {
            sql.append(" WHERE status = :status");
            params.addValue("status", status);
        }
        sql.append(" ORDER BY id DESC LIMIT :limit OFFSET :offset");
        params.addValue("limit", limit).addValue("offset", offset);
        return jdbc.query(sql.toString(), params, ROW_MAPPER);
    }

    @Override
    public long count(String status) {
        StringBuilder sql = new StringBuilder("SELECT count(*) FROM moderation.sanction_appeal");
        MapSqlParameterSource params = new MapSqlParameterSource();
        if (status != null) {
            sql.append(" WHERE status = :status");
            params.addValue("status", status);
        }
        Long count = jdbc.queryForObject(sql.toString(), params, Long.class);
        return count == null ? 0 : count;
    }

    @Override
    public Optional<AppealRow> markHandled(long appealId, String status, String reviewNote, long reviewedBy) {
        return jdbc.query("""
                UPDATE moderation.sanction_appeal
                SET status = :status, reviewed_by = :reviewedBy,
                    review_note = :reviewNote, reviewed_at = CURRENT_TIMESTAMP
                WHERE id = :id AND status = 'PENDING'
                RETURNING %s
                """.formatted(COLUMNS),
                Map.of("id", appealId, "status", status,
                        "reviewNote", reviewNote == null ? "" : reviewNote,
                        "reviewedBy", reviewedBy),
                ROW_MAPPER).stream().findFirst();
    }

    private static AppealRow mapRow(ResultSet rs, int rowNum) throws SQLException {
        long reviewedBy = rs.getLong("reviewed_by");
        boolean hasReviewer = !rs.wasNull();
        return new AppealRow(
                rs.getLong("id"),
                rs.getLong("sanction_id"),
                rs.getLong("user_id"),
                rs.getString("reason"),
                rs.getString("status"),
                hasReviewer ? reviewedBy : null,
                rs.getString("review_note"),
                instant(rs, "reviewed_at"),
                instant(rs, "created_at"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
