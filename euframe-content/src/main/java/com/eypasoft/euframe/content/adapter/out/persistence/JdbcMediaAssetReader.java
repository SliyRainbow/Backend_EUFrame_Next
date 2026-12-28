package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.application.port.out.MediaAssetReader;
import com.eypasoft.euframe.content.domain.model.MediaAsset;
import com.eypasoft.euframe.content.api.model.MediaAssetStatus;
import com.eypasoft.euframe.content.api.model.MediaKind;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

@Repository
public class JdbcMediaAssetReader implements MediaAssetReader {

    private static final TypeReference<Map<String, Object>> METADATA_TYPE = new TypeReference<>() { };
    private static final String SELECT_COLUMNS = """
            SELECT id, owner_id, storage_location_code, bucket_name, storage_key, provider_object_id, original_filename,
                   media_kind, mime_type, byte_size, sha256, width, height, duration_ms, status,
                   metadata, created_at, updated_at, version, publicly_readable
            FROM content.media_asset
            """;

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public JdbcMediaAssetReader(NamedParameterJdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    @Override
    public Optional<MediaAsset> findById(long assetId) {
        if (assetId <= 0) return Optional.empty();
        return jdbc.query(SELECT_COLUMNS + " WHERE id = :id", Map.of("id", assetId), this::mapAsset)
                .stream()
                .findFirst();
    }

    @Override
    public Map<Long, MediaAsset> findAllById(Collection<Long> assetIds) {
        if (assetIds == null || assetIds.isEmpty()) return Map.of();
        var params = new MapSqlParameterSource("ids", assetIds.stream().filter(id -> id != null && id > 0).distinct().toList());
        if (((Collection<?>) params.getValue("ids")).isEmpty()) return Map.of();

        Map<Long, MediaAsset> result = new LinkedHashMap<>();
        for (MediaAsset asset : jdbc.query(SELECT_COLUMNS + " WHERE id IN (:ids)", params, this::mapAsset)) {
            result.put(asset.id(), asset);
        }
        return Map.copyOf(result);
    }

    private MediaAsset mapAsset(ResultSet rs, int rowNumber) throws SQLException {
        return new MediaAsset(
                rs.getLong("id"),
                rs.getLong("owner_id"),
                rs.getString("storage_location_code"),
                rs.getString("bucket_name"),
                rs.getString("storage_key"),
                rs.getString("provider_object_id"),
                rs.getString("original_filename"),
                MediaKind.valueOf(rs.getString("media_kind")),
                rs.getString("mime_type"),
                rs.getLong("byte_size"),
                rs.getString("sha256"),
                nullableInteger(rs, "width"),
                nullableInteger(rs, "height"),
                nullableLong(rs, "duration_ms"),
                MediaAssetStatus.valueOf(rs.getString("status")),
                readMetadata(rs.getString("metadata")),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getObject("updated_at", OffsetDateTime.class).toInstant(),
                rs.getLong("version"),
                rs.getBoolean("publicly_readable")
        );
    }

    private Map<String, Object> readMetadata(String json) throws SQLException {
        try {
            return json == null || json.isBlank() ? Map.of() : objectMapper.readValue(json, METADATA_TYPE);
        } catch (JsonProcessingException exception) {
            throw new SQLException("Invalid media asset metadata JSON", exception);
        }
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
