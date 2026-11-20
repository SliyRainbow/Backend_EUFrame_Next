package com.eypasoft.euframe;

import com.eypasoft.euframe.testsupport.PostgresTestImage;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProductDiscountMigrationTest {
    @Test
    void preservesExistingTimedPromotionsAndEnablesNamedOngoingPromotions() {
        try (var postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            var source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            Flyway.configure().dataSource(source).target("125").load().migrate();
            var jdbc = new JdbcTemplate(source);
            long owner = jdbc.queryForObject("""
                    INSERT INTO identity.user_account(username,password,role,status,created_at,updated_at)
                    VALUES ('discount-migration','x','USER',1,now(),now()) RETURNING id
                    """, Long.class);
            long merchant = jdbc.queryForObject("INSERT INTO commerce.merchant(owner_user_id,display_name) VALUES (?, '折扣测试店') RETURNING id",
                    Long.class, owner);
            long product = jdbc.queryForObject("INSERT INTO commerce.product(merchant_id,title) VALUES (?, '迁移测试商品') RETURNING id",
                    Long.class, merchant);
            jdbc.update("""
                    INSERT INTO commerce.product_flash_sale(product_id,discount_rate,starts_at,ends_at,version)
                    VALUES (?,0.85,'2026-11-20T00:00:00Z','2026-11-27T00:00:00Z',7)
                    """, product);
            var previous = jdbc.queryForMap("SELECT * FROM commerce.product_flash_sale WHERE product_id=?", product);

            var flyway = Flyway.configure().dataSource(source).load();
            flyway.migrate();
            var migrated = jdbc.queryForMap("SELECT * FROM commerce.product_discount WHERE product_id=?", product);
            assertThat(migrated.remove("name")).isNull();
            assertThat(migrated).isEqualTo(previous);
            assertThat(jdbc.queryForObject("SELECT to_regclass('commerce.product_flash_sale') IS NULL", Boolean.class)).isTrue();
            jdbc.update("UPDATE commerce.product_discount SET name='消费立减', ends_at=NULL WHERE product_id=?", product);
            assertThat(jdbc.queryForMap("SELECT name,ends_at FROM commerce.product_discount WHERE product_id=?", product))
                    .containsEntry("name", "消费立减").containsEntry("ends_at", null);
            assertThatThrownBy(() -> jdbc.update("UPDATE commerce.product_discount SET ends_at='2027-01-01T00:00:00Z' WHERE product_id=?", product))
                    .hasMessageContaining("ck_product_discount_window");
            assertThatThrownBy(() -> jdbc.update("UPDATE commerce.product_discount SET name=' ' WHERE product_id=?", product))
                    .hasMessageContaining("ck_product_discount_name");
            assertThat(flyway.migrate().migrationsExecuted).isZero();
            jdbc.update("DELETE FROM commerce.product WHERE id=?", product);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM commerce.product_discount WHERE product_id=?", Long.class, product)).isZero();
        }
    }
}
