package com.eypasoft.euframe;

import com.eypasoft.euframe.testsupport.PostgresTestImage;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;

import java.sql.DriverManager;

import static org.assertj.core.api.Assertions.assertThat;

class LegacyOrderImageRepairMigrationTest {
    @Test
    void quarantinesUnverifiedLegacyImagesAndPreservesLaterOrderSnapshots() throws Exception {
        try (var postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            migrate(postgres, "133");
            try (var connection = DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                 var sql = connection.createStatement()) {
                sql.execute("""
                        INSERT INTO identity.user_account(id,username,password,role,status,created_at,updated_at)
                        VALUES(99001,'image-owner','unused','USER',1,now(),now());
                        INSERT INTO commerce.merchant(id,owner_user_id,display_name) VALUES(99001,99001,'Image shop');
                        INSERT INTO commerce.shop_order(id,order_no,buyer_user_id,merchant_id,total_points,created_at)
                        VALUES(99001,'legacy-image',99001,99001,10,'2020-01-01'),
                              (99002,'new-image',99001,99001,10,'2099-01-01');
                        INSERT INTO commerce.order_line(id,order_id,product_title,sku_name,unit_price_points,quantity,line_total_points,image_url)
                        VALUES(99001,99001,'Identical name','Standard',10,1,10,'https://example.test/unverified.png'),
                              (99002,99002,'Identical name','Standard',10,1,10,'https://example.test/original.png');
                        """);
                migrate(postgres, "134");
                try (var rows = sql.executeQuery("SELECT id,image_url FROM commerce.order_line ORDER BY id")) {
                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getString("image_url")).isNull();
                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getString("image_url")).isEqualTo("https://example.test/original.png");
                }
                try (var rows = sql.executeQuery("SELECT order_line_id,previous_url FROM commerce.order_line_image_review")) {
                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getLong(1)).isEqualTo(99001);
                    assertThat(rows.getString(2)).isEqualTo("https://example.test/unverified.png");
                    assertThat(rows.next()).isFalse();
                }
            }
        }
    }

    private void migrate(PostgreSQLContainer<?> database, String target) {
        Flyway.configure().dataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword())
                .locations("classpath:db/migration").target(target).load().migrate();
    }
}
