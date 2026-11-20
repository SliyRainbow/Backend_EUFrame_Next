package com.eypasoft.euframe.commerce.product.adapter.out.persistence;

import com.eypasoft.euframe.commerce.product.application.port.out.ProductDescriptionImages;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Map;
import java.util.Set;

@Repository
public class JdbcProductDescriptionImages implements ProductDescriptionImages {
    private final NamedParameterJdbcTemplate jdbc;

    public JdbcProductDescriptionImages(NamedParameterJdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override
    public void replace(long productId, Set<Long> assetIds) {
        jdbc.update("DELETE FROM commerce.product_description_image WHERE product_id = :id", Map.of("id", productId));
        if (assetIds.isEmpty()) return;
        var batch = assetIds.stream().sorted().map(id -> new MapSqlParameterSource("product", productId).addValue("asset", id))
                .toArray(MapSqlParameterSource[]::new);
        jdbc.batchUpdate("INSERT INTO commerce.product_description_image(product_id, asset_id) VALUES (:product, :asset)", batch);
    }
}
