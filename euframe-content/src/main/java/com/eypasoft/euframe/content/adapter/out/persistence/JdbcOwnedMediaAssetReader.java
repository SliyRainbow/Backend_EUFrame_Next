package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.application.port.out.OwnedMediaAssetReader;
import com.eypasoft.euframe.content.domain.model.MediaAssetStatus;
import com.eypasoft.euframe.content.domain.model.MediaKind;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Repository
public class JdbcOwnedMediaAssetReader implements OwnedMediaAssetReader {
    private static final String SELECT_SUMMARY = """
            SELECT id, original_filename, media_kind, mime_type, byte_size,
                   width, height, duration_ms, status, created_at, %s AS in_use
            FROM content.media_asset asset
            """.formatted(MediaAssetUsageSql.IN_USE);

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcOwnedMediaAssetReader(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<SummaryRow> findOwned(Query query) {
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("ownerId", query.ownerId())
                .addValue("status", query.status().name())
                .addValue("limit", query.limit());
        StringBuilder sql = new StringBuilder(SELECT_SUMMARY)
                .append(" WHERE owner_id = :ownerId AND status = :status ");
        if (query.kind() != null) {
            sql.append(" AND media_kind = :kind ");
            parameters.addValue("kind", query.kind().name());
        }
        if (query.cursor() != null) {
            sql.append(" AND (created_at, id) < (:cursorCreatedAt, :cursorId) ");
            parameters.addValue("cursorCreatedAt",
                    OffsetDateTime.ofInstant(query.cursor().createdAt(), ZoneOffset.UTC));
            parameters.addValue("cursorId", query.cursor().id());
        }
        sql.append(" ORDER BY created_at DESC, id DESC LIMIT :limit ");
        return jdbc.query(sql.toString(), parameters, this::mapSummary);
    }

    @Override
    public Map<Long, SummaryRow> findOwnedByIds(long ownerId, Collection<Long> assetIds) {
        if (assetIds == null || assetIds.isEmpty()) return Map.of();
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("ownerId", ownerId)
                .addValue("ids", assetIds);
        Map<Long, SummaryRow> result = new LinkedHashMap<>();
        for (SummaryRow row : jdbc.query(
                SELECT_SUMMARY + " WHERE owner_id = :ownerId AND id IN (:ids)",
                parameters,
                this::mapSummary)) {
            result.put(row.id(), row);
        }
        return Map.copyOf(result);
    }

    private SummaryRow mapSummary(ResultSet rs, int rowNumber) throws SQLException {
        return new SummaryRow(
                rs.getLong("id"),
                rs.getString("original_filename"),
                MediaKind.valueOf(rs.getString("media_kind")),
                rs.getString("mime_type"),
                rs.getLong("byte_size"),
                nullableInteger(rs, "width"),
                nullableInteger(rs, "height"),
                nullableLong(rs, "duration_ms"),
                MediaAssetStatus.valueOf(rs.getString("status")),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(), rs.getBoolean("in_use"));
    }

    private static Integer nullableInteger(ResultSet rs, String column) throws SQLException {
        int value = rs.getInt(column);
        return rs.wasNull() ? null : value;
    }

    private static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }
}
