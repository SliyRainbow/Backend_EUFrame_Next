package com.eypasoft.euframe;

import com.eypasoft.euframe.testsupport.PostgresTestImage;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;

/** 验证商品正文一次性转换保留文字语义与图片授权边界。 */
class CanonicalProductDescriptionMigrationTest {
    @Test
    void convertsLiteralTextOnceWithoutReinterpretingMarkupOrChangingRichDescriptions() {
        try (var postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            var source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            Flyway.configure().dataSource(source).target("124").load().migrate();
            var jdbc = new JdbcTemplate(source);
            long owner = jdbc.queryForObject("""
                    INSERT INTO identity.user_account(username,password,role,status,created_at,updated_at)
                    VALUES ('description-migration','x','USER',1,now(),now()) RETURNING id
                    """, Long.class);
            long merchant = jdbc.queryForObject("""
                    INSERT INTO commerce.merchant(owner_user_id,display_name) VALUES (?, '图文测试店') RETURNING id
                    """, Long.class, owner);
            long asset = jdbc.queryForObject("""
                    INSERT INTO content.media_asset(owner_id,storage_location_code,bucket_name,storage_key,
                            original_filename,media_kind,mime_type,byte_size,status)
                    VALUES (?, 'local', '', 'description.png', 'description.png', 'IMAGE', 'image/png', 128, 'READY') RETURNING id
                    """, Long.class, owner);
            String image = "<img src=\"/api/content/media-assets/" + asset + "/content\">";
            String rich = "<h2>工艺</h2><p>文字 &amp; 说明</p>" + image;
            long textProduct = product(jdbc, merchant, "1 < 2 & 3\r\n第二行\r第三行\n&amp;\n" + image, "PLAIN_TEXT");
            long richProduct = product(jdbc, merchant, rich, "HTML");
            long emptyProduct = product(jdbc, merchant, "", "PLAIN_TEXT");
            long nullProduct = product(jdbc, merchant, null, "PLAIN_TEXT");
            jdbc.update("INSERT INTO commerce.product_description_image(product_id,asset_id) VALUES (?,?)", richProduct, asset);

            var flyway = Flyway.configure().dataSource(source).load();
            flyway.migrate();

            assertThat(description(jdbc, textProduct)).isEqualTo("<p>1 &lt; 2 &amp; 3<br>第二行<br>第三行<br>&amp;amp;<br>"
                    + "&lt;img src=\"/api/v1/media/" + asset + "/content\"&gt;</p>");
            assertThat(description(jdbc, richProduct)).isEqualTo(rich.replace("/api/content/media-assets/", "/api/v1/media/"));
            assertThat(description(jdbc, emptyProduct)).isNull();
            assertThat(description(jdbc, nullProduct)).isNull();
            assertThat(jdbc.queryForList("SELECT product_id FROM commerce.product_description_image WHERE asset_id=?", Long.class, asset))
                    .containsExactly(richProduct);
            assertThat(jdbc.queryForObject("""
                    SELECT count(*) FROM information_schema.columns
                    WHERE table_schema='commerce' AND table_name='product' AND column_name='description_format'
                    """, Long.class)).isZero();
            assertThat(flyway.migrate().migrationsExecuted).isZero();
            assertThat(description(jdbc, textProduct)).contains("&amp;amp;").doesNotContain("&amp;lt;");
        }
    }

    private long product(JdbcTemplate jdbc, long merchant, String description, String format) {
        return jdbc.queryForObject("""
                INSERT INTO commerce.product(merchant_id,title,description,description_format)
                VALUES (?, '迁移测试', ?, ?) RETURNING id
                """, Long.class, merchant, description, format);
    }

    private String description(JdbcTemplate jdbc, long product) {
        return jdbc.queryForObject("SELECT description FROM commerce.product WHERE id=?", String.class, product);
    }
}
