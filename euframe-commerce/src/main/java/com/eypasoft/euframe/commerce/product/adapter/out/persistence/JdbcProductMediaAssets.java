package com.eypasoft.euframe.commerce.product.adapter.out.persistence;

import com.eypasoft.euframe.commerce.product.application.port.out.ProductMediaAssetPort;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Map;
import java.util.Set;

/**
 * 基于 JDBC 维护 {@code commerce.product_media_asset} 关联表。
 */
@Repository
public class JdbcProductMediaAssets implements ProductMediaAssetPort {

    private final NamedParameterJdbcTemplate jdbc;

    public JdbcProductMediaAssets(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void replace(long productId, Set<Long> assetIds) {
        jdbc.update("DELETE FROM commerce.product_media_asset WHERE product_id = :id", Map.of("id", productId));
        if (assetIds == null || assetIds.isEmpty()) return;
        MapSqlParameterSource[] batch = assetIds.stream()
                .sorted()
                .map(assetId -> new MapSqlParameterSource("product", productId).addValue("asset", assetId))
                .toArray(MapSqlParameterSource[]::new);
        jdbc.batchUpdate(
                "INSERT INTO commerce.product_media_asset (product_id, asset_id) VALUES (:product, :asset)",
                batch);
    }
}
