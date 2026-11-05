package com.eypasoft.euframe.content.adapter.out.persistence;

import com.eypasoft.euframe.content.application.port.out.MediaAssetManagementPort;
import com.eypasoft.euframe.content.application.port.out.MediaAssetDeletionPort;
import com.eypasoft.euframe.content.domain.model.MediaAssetStatus;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public class JdbcMediaAssetManagementAdapter implements MediaAssetManagementPort, MediaAssetDeletionPort {
    private final NamedParameterJdbcTemplate jdbc;

    public JdbcMediaAssetManagementAdapter(NamedParameterJdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override
    public Optional<OwnedAsset> lockOwned(long ownerId, long assetId) {
        return jdbc.query("""
                SELECT original_filename, status FROM content.media_asset
                WHERE id = :id AND owner_id = :owner FOR UPDATE
                """, Map.of("id", assetId, "owner", ownerId), (rs, row) ->
                new OwnedAsset(rs.getString("original_filename"), MediaAssetStatus.valueOf(rs.getString("status"))))
                .stream().findFirst();
    }

    @Override
    public boolean isInUse(long assetId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT " + MediaAssetUsageSql.IN_USE
                + " FROM content.media_asset asset WHERE asset.id = :id", Map.of("id", assetId), Boolean.class));
    }

    @Override
    public void rename(long assetId, String filename) {
        jdbc.update("""
                UPDATE content.media_asset SET original_filename = :filename,
                    updated_at = CURRENT_TIMESTAMP, version = version + 1 WHERE id = :id
                """, Map.of("id", assetId, "filename", filename));
    }

    @Override
    public void delete(long assetId) {
        jdbc.update("""
                UPDATE content.media_asset SET status = 'DELETED', updated_at = CURRENT_TIMESTAMP,
                    version = version + 1 WHERE id = :id
                """, Map.of("id", assetId));
        jdbc.update("INSERT INTO content.media_asset_deletion (asset_id) VALUES (:id) ON CONFLICT DO NOTHING",
                Map.of("id", assetId));
    }

    @Override
    public List<PendingDeletion> pending(int limit) {
        return jdbc.query("""
                SELECT a.id, a.storage_location_code, a.storage_key, a.provider_object_id
                FROM content.media_asset_deletion d JOIN content.media_asset a ON a.id = d.asset_id
                WHERE d.completed_at IS NULL AND d.next_attempt_at <= CURRENT_TIMESTAMP AND a.status = 'DELETED'
                ORDER BY d.next_attempt_at, d.asset_id LIMIT :limit
                """, Map.of("limit", limit), (rs, row) -> new PendingDeletion(rs.getLong("id"),
                rs.getString("storage_location_code"), rs.getString("storage_key"), rs.getString("provider_object_id")));
    }

    @Override
    public void complete(long assetId) {
        jdbc.update("UPDATE content.media_asset_deletion SET completed_at = CURRENT_TIMESTAMP WHERE asset_id = :id",
                Map.of("id", assetId));
    }

    @Override
    public void retry(long assetId) {
        jdbc.update("""
                UPDATE content.media_asset_deletion SET attempts = attempts + 1,
                    next_attempt_at = CURRENT_TIMESTAMP + make_interval(secs => LEAST(3600, 30 * power(2, LEAST(attempts, 7)))::int)
                WHERE asset_id = :id AND completed_at IS NULL
                """, Map.of("id", assetId));
    }
}
