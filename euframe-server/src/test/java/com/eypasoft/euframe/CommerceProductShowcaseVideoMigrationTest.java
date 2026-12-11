package com.eypasoft.euframe;

import com.eypasoft.euframe.testsupport.PostgresTestImage;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;

import java.sql.DriverManager;
import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 验证 V149 迁移为商品表添加头图介绍视频列与非空约束、同步站内媒体引用触发器，
 * 并回填旧站迁移商品《伟大战争：天角落日》第三批预售（已结束）的介绍视频资产。
 */
class CommerceProductShowcaseVideoMigrationTest {

    @Test
    void backfillsLegacyProductVideoAndProtectsReferencedVideoAssetFromDeletion() throws Exception {
        try (var postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            migrate(postgres, "148");
            try (var connection = DriverManager.getConnection(
                    postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                 var sql = connection.createStatement()) {
                sql.execute("""
                        INSERT INTO identity.user_account(id, username, password, role, status, created_at, updated_at)
                        VALUES (99401, 'legacy-shop-owner', 'unused', 'USER', 1, now(), now());

                        INSERT INTO commerce.merchant(id, owner_user_id, display_name, status)
                        VALUES (99411, 99401, '桌游工坊', 'ACTIVE');

                        INSERT INTO content.media_asset(
                            id, owner_id, storage_location_code, bucket_name, storage_key, original_filename,
                            media_kind, mime_type, byte_size, status
                        ) VALUES
                            (99421, 99401, 's3', 'content',
                             'uploads/2026/02/20260216173934618-伟大战争天角落日桌游封面-scaled.png',
                             'cover.png', 'IMAGE', 'image/png', 1024, 'READY'),
                            (99422, 99401, 's3', 'content',
                             'uploads/2026/02/20260216191858378-petal_20260130_001505.mp4',
                             'intro.mp4', 'VIDEO', 'video/mp4', 4096, 'READY');

                        INSERT INTO commerce.product(
                            id, merchant_id, title, cover_url, status, listed_at, created_at, updated_at, version
                        ) VALUES (
                            99431, 99411, '《伟大战争：天角落日》第三批预售（已结束）',
                            '/api/v1/media/99421/content', 'LISTED', now(), now(), now(), 0
                        );
                        """);

                migrate(postgres, "149");

                try (var rows = sql.executeQuery("SELECT video_url FROM commerce.product WHERE id = 99431")) {
                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getString("video_url")).isEqualTo("/api/v1/media/99422/content");
                }

                try (var refs = sql.executeQuery("""
                        SELECT count(*) FROM commerce.product_media_asset
                        WHERE product_id = 99431 AND asset_id = 99422
                        """)) {
                    assertThat(refs.next()).isTrue();
                    assertThat(refs.getInt(1)).isEqualTo(1);
                }

                try (var siteRefs = sql.executeQuery("""
                        SELECT count(*) FROM content.site_media_reference
                        WHERE source_kind = 'commerce.product' AND source_id = '99431' AND asset_id = 99422
                        """)) {
                    assertThat(siteRefs.next()).isTrue();
                    assertThat(siteRefs.getInt(1)).isEqualTo(1);
                }

                assertThatThrownBy(() -> sql.execute(
                        "UPDATE commerce.product SET video_url = '   ' WHERE id = 99431"))
                        .isInstanceOf(SQLException.class);

                assertThatThrownBy(() -> sql.execute(
                        "UPDATE content.media_asset SET status = 'DELETED' WHERE id = 99422"))
                        .isInstanceOf(SQLException.class);
            }
        }
    }

    private static void migrate(PostgreSQLContainer<?> postgres, String target) {
        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration")
                .target(target)
                .load()
                .migrate();
    }
}
