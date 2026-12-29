package com.eypasoft.euframe.moderation.adapter.out.persistence;

import com.eypasoft.euframe.moderation.application.port.out.ReportPersistencePort;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public class JdbcReportAdapter implements ReportPersistencePort {

    private static final String SELECT_COLUMNS = """
            SELECT id, target_type, target_id, reporter_id, reason, detail,
                   status, handled_by, handled_note, handled_at, created_at
            FROM moderation.report
            """;

    private static final RowMapper<ReportRecord> ROW_MAPPER = JdbcReportAdapter::mapRow;

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcReportAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional
    public boolean insert(String targetType, long targetId, long reporterId, String reason, String detail) {
        return jdbc.update("""
                    INSERT INTO moderation.report (target_type, target_id, reporter_id, reason, detail)
                    VALUES (:targetType, :targetId, :reporterId, :reason, :detail)
                    ON CONFLICT (target_type, target_id, reporter_id) WHERE status = 'OPEN' DO NOTHING
                    """, Map.of("targetType", targetType, "targetId", targetId,
                    "reporterId", reporterId, "reason", reason, "detail", detail)) > 0;
    }

    @Override
    public Optional<ReportRecord> findById(long reportId) {
        return jdbc.query(SELECT_COLUMNS + " WHERE id = :id", Map.of("id", reportId), ROW_MAPPER)
                .stream().findFirst();
    }

    @Override
    public List<ReportRecord> page(String status, String targetType, long offset, int limit) {
        StringBuilder sql = new StringBuilder(SELECT_COLUMNS);
        MapSqlParameterSource params = filters(sql, status, targetType);
        sql.append(" ORDER BY id DESC LIMIT :limit OFFSET :offset");
        params.addValue("limit", limit).addValue("offset", offset);
        return jdbc.query(sql.toString(), params, ROW_MAPPER);
    }

    @Override
    public long count(String status, String targetType) {
        StringBuilder sql = new StringBuilder("SELECT count(*) FROM moderation.report");
        MapSqlParameterSource params = filters(sql, status, targetType);
        Long count = jdbc.queryForObject(sql.toString(), params, Long.class);
        return count == null ? 0 : count;
    }

    @Override
    public List<ReportRecord> pageByReporter(long reporterId, String status, long offset, int limit) {
        StringBuilder sql = new StringBuilder(SELECT_COLUMNS).append(" WHERE reporter_id = :reporterId");
        MapSqlParameterSource params = new MapSqlParameterSource("reporterId", reporterId);
        if (status != null) {
            sql.append(" AND status = :status");
            params.addValue("status", status);
        }
        sql.append(" ORDER BY id DESC LIMIT :limit OFFSET :offset");
        params.addValue("limit", limit).addValue("offset", offset);
        return jdbc.query(sql.toString(), params, ROW_MAPPER);
    }

    @Override
    public long countByReporter(long reporterId, String status) {
        StringBuilder sql = new StringBuilder("SELECT count(*) FROM moderation.report WHERE reporter_id = :reporterId");
        MapSqlParameterSource params = new MapSqlParameterSource("reporterId", reporterId);
        if (status != null) {
            sql.append(" AND status = :status");
            params.addValue("status", status);
        }
        Long count = jdbc.queryForObject(sql.toString(), params, Long.class);
        return count == null ? 0 : count;
    }

    @Override
    public Map<String, Long> countOpenByTargetType() {
        Map<String, Long> counts = new HashMap<>();
        jdbc.query("""
                SELECT target_type, count(*) AS total
                FROM moderation.report WHERE status = 'OPEN'
                GROUP BY target_type
                """, rs -> {
            counts.put(rs.getString("target_type"), rs.getLong("total"));
        });
        return counts;
    }

    @Override
    @Transactional
    public boolean markHandled(long reportId, String resolution, String note, long operatorId) {
        return jdbc.update("""
                UPDATE moderation.report
                SET status = :resolution, handled_by = :operatorId,
                    handled_note = :note, handled_at = CURRENT_TIMESTAMP
                WHERE id = :id AND status = 'OPEN'
                """, Map.of("id", reportId, "resolution", resolution,
                "note", note == null ? "" : note, "operatorId", operatorId)) > 0;
    }

    /** status / targetType 为 null 时不参与过滤；两者都是服务层校验过的枚举名，不存在注入面。 */
    private static MapSqlParameterSource filters(StringBuilder sql, String status, String targetType) {
        MapSqlParameterSource params = new MapSqlParameterSource();
        List<String> conditions = new java.util.ArrayList<>();
        if (status != null) {
            conditions.add("status = :status");
            params.addValue("status", status);
        }
        if (targetType != null) {
            conditions.add("target_type = :targetType");
            params.addValue("targetType", targetType);
        }
        if (!conditions.isEmpty()) {
            sql.append(" WHERE ").append(String.join(" AND ", conditions));
        }
        return params;
    }

    private static ReportRecord mapRow(ResultSet rs, int rowNum) throws SQLException {
        long handledBy = rs.getLong("handled_by");
        boolean hasHandler = !rs.wasNull();
        return new ReportRecord(
                rs.getLong("id"),
                rs.getString("target_type"),
                rs.getLong("target_id"),
                rs.getLong("reporter_id"),
                rs.getString("reason"),
                rs.getString("detail"),
                rs.getString("status"),
                hasHandler ? handledBy : null,
                rs.getString("handled_note"),
                instant(rs, "handled_at"),
                instant(rs, "created_at"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
