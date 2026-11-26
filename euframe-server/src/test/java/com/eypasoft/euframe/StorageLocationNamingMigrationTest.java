package com.eypasoft.euframe;

import com.eypasoft.euframe.testsupport.PostgresTestImage;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

import javax.sql.DataSource;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * V97：存储位置与媒体资产的命名、约束整理。先迁到 V96 播种，再迁 V97 核对。
 */
class StorageLocationNamingMigrationTest {
    private static final long OWNER = 9_897_001L;

    @Test
    void namesTheLocationColumnsAfterWhatTheyHoldAndTightensTheirRules() {
        try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            DataSource source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            Flyway.configure().dataSource(source).target("96").load().migrate();
            JdbcTemplate jdbc = new JdbcTemplate(source);
            jdbc.update("""
                    INSERT INTO identity.user_account(id, username, password, role, status, created_at, updated_at, version, token_version)
                    VALUES (?, 'v97-owner', 'x', 'USER', 1, now(), now(), 0, 0)
                    """, OWNER);
            jdbc.update("""
                    INSERT INTO system.storage_location (location_code, display_name, provider_kind, endpoint_origin, region,
                                                         bucket_name, credential_reference, delivery_mode, settings_json)
                    VALUES ('archive', '归档', 'local', '', '', '', 'ENV_REF', 'application-stream', '{"root":"./archive"}')
                    """);
            long external = assetBefore(jdbc, 1, "LEGACY_REMOTE", "", "https://legacy.example.test/a.png");
            long stored = assetBefore(jdbc, 2, "archive", "", "2023/10/a.png");
            // 旧站导入把同一个文件登记过两次，唯一键靠 bucket_name 区分：V97 不碰它
            long importedTwice = assetBefore(jdbc, 3, "archive", "wordpress", "2023/10/a.png");
            // 早期写进去的大写代码：运行时查位置不分大小写，迁移后统一成小写
            long uppercase = assetBefore(jdbc, 6, "ARCHIVE", "", "2023/10/b.png");

            Flyway.configure().dataSource(source).target("97").load().migrate();

            assertThat(jdbc.queryForList("""
                    SELECT storage_location_code || '|' || bucket_name FROM content.media_asset WHERE id IN (?, ?, ?, ?) ORDER BY id
                    """, String.class, external, stored, importedTwice, uppercase))
                    .containsExactly("legacy-remote|", "archive|", "archive|wordpress", "archive|");
            assertThat(columns(jdbc, "content", "media_asset")).contains("storage_location_code").doesNotContain("storage_provider");
            assertThat(columns(jdbc, "content", "media_upload_session"))
                    .contains("storage_location_code").doesNotContain("storage_provider");
            assertThat(jdbc.queryForObject("""
                    SELECT character_maximum_length FROM information_schema.columns
                    WHERE table_schema = 'content' AND table_name = 'media_asset' AND column_name = 'storage_location_code'
                    """, Integer.class)).isEqualTo(64);
            assertThat(jdbc.queryForList("SELECT indexname FROM pg_indexes WHERE schemaname = 'content' AND tablename = 'media_asset'",
                    String.class)).contains("uk_media_asset_location_object").doesNotContain("uk_media_asset_provider_object");

            // 位置表：V7 的旧列删掉，主键、唯一约束与 id 序列跟表名一致；设置原样留着
            assertThat(columns(jdbc, "system", "storage_location"))
                    .doesNotContain("endpoint_origin", "region", "bucket_name", "credential_reference")
                    .contains("location_code", "settings_json", "encrypted_secrets");
            assertThat(jdbc.queryForObject("SELECT settings_json FROM system.storage_location WHERE location_code = 'archive'",
                    String.class)).isEqualTo("{\"root\":\"./archive\"}");
            // V97 renames explicit constraints. PostgreSQL 18+ also exposes generated NOT NULL constraint names.
            assertThat(jdbc.queryForList("""
                    SELECT conname FROM pg_constraint
                    WHERE conrelid = 'system.storage_location'::regclass AND contype <> 'n'
                    """,
                    String.class))
                    .contains("storage_location_pkey", "uk_storage_location_code", "ck_storage_location_delivery_mode")
                    .noneMatch(name -> name.startsWith("media_") || name.startsWith("uk_media_"));
            assertThat(jdbc.queryForList("""
                    SELECT column_name FROM information_schema.columns
                    WHERE table_schema = 'system' AND table_name = 'storage_location' AND is_nullable = 'NO'
                    """, String.class)).contains("id", "location_code", "provider_kind", "created_at");
            assertThat(jdbc.queryForObject("SELECT pg_get_serial_sequence('system.storage_location', 'id')", String.class))
                    .isEqualTo("system.storage_location_id_seq");
            jdbc.update("""
                    INSERT INTO system.storage_location (location_code, display_name, provider_kind, delivery_mode, settings_json)
                    VALUES ('archive-2', '归档二', 'local', 'application-stream', '{}')
                    """);

            // 交付方式只认后端的三种代码；位置代码只认小写，与位置表同一规则
            assertThatThrownBy(() -> jdbc.update(
                    "UPDATE system.storage_location SET delivery_mode = 'cdn' WHERE location_code = 'archive'"))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThatThrownBy(() -> assetAfter(jdbc, 4, "LEGACY_REMOTE", "https://legacy.example.test/b.png"))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThat(assetAfter(jdbc, 5, "legacy-remote", "https://legacy.example.test/c.png")).isPositive();
        }
    }

    private static long assetBefore(JdbcTemplate jdbc, long index, String location, String bucket, String key) {
        long id = 9_897_100L + index;
        jdbc.update("""
                INSERT INTO content.media_asset (id, owner_id, storage_provider, bucket_name, storage_key, media_kind, mime_type,
                                                 byte_size, sha256, status)
                VALUES (?, ?, ?, ?, ?, 'IMAGE', 'image/png', 0, repeat('0', 64), 'READY')
                """, id, OWNER, location, bucket, key);
        return id;
    }

    private static long assetAfter(JdbcTemplate jdbc, long index, String location, String key) {
        long id = 9_897_100L + index;
        jdbc.update("""
                INSERT INTO content.media_asset (id, owner_id, storage_location_code, bucket_name, storage_key, media_kind,
                                                 mime_type, byte_size, sha256, status)
                VALUES (?, ?, ?, '', ?, 'IMAGE', 'image/png', 0, repeat('0', 64), 'READY')
                """, id, OWNER, location, key);
        return id;
    }

    private static List<String> columns(JdbcTemplate jdbc, String schema, String table) {
        return jdbc.queryForList("SELECT column_name FROM information_schema.columns WHERE table_schema = ? AND table_name = ?",
                String.class, schema, table);
    }
}
