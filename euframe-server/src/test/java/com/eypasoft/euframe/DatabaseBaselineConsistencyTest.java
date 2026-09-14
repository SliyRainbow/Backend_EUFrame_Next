package com.eypasoft.euframe;

import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Testcontainers 的集成 schema 是正式迁移结果的 schema-only 快照。
 * 完整迁移可执行性由 DatabaseMigrationTest 在空库与 pre-Flyway 数据库上验证；
 * 本测试守住 V7 上传结构、V8 媒体目录索引与 V9 创作者查询索引，防止测试 schema 漂移。
 */
class DatabaseBaselineConsistencyTest {

    @Test
    void productionMigrationsMatchIntegrationSchema() throws Exception {
        String multipart = normalizedResource("db/migration/V7__object_storage_multipart.sql");
        String mediaCatalogIndex = normalizedResource("db/migration/V8__media_asset_catalog_ready_index.sql");
        String creatorDashboardIndex = normalizedResource("db/migration/V9__creator_dashboard_index.sql");
        String integrationSchema = normalizedResource("euframe-integration-schema.sql");

        assertThat(multipart)
                .contains("CREATE TABLE content.media_upload_part")
                .contains("CREATE TABLE content.media_storage_location")
                .contains("provider_upload_id character varying(255)")
                .contains("idempotency_key    uuid");
        assertThat(mediaCatalogIndex)
                .contains("CREATE INDEX idx_media_asset_owner_kind_ready_created")
                .contains("(owner_id, media_kind, created_at DESC, id DESC)")
                .contains("WHERE status = 'READY'");
        assertThat(creatorDashboardIndex)
                .contains("CREATE INDEX idx_article_author_status_updated")
                .contains("(author_id, status, updated_at DESC, id DESC)")
                .contains("WHERE deleted_at IS NULL");
        assertThat(integrationSchema)
                .contains("CREATE TABLE content.media_upload_part")
                .contains("upload_strategy character varying(32)")
                .contains("provider_upload_id character varying(255)")
                .contains("idempotency_key uuid")
                .contains("'ABORTED'::character varying")
                .contains("ADD CONSTRAINT fk_media_upload_part_session FOREIGN KEY (session_id)")
                .contains("CREATE INDEX idx_media_asset_owner_kind_ready_created")
                .contains("(owner_id, media_kind, created_at DESC, id DESC)")
                .contains("'READY'::text")
                .contains("CREATE INDEX idx_article_author_status_updated")
                .contains("(author_id, status, updated_at DESC, id DESC)")
                .contains("WHERE (deleted_at IS NULL)")
                // V41 刷新会话：迁移与 Testcontainers 快照必须同构，否则集成测试假绿。
                .contains("CREATE TABLE identity.auth_session")
                .contains("refresh_selector character varying(43)")
                .contains("refresh_verifier_hash character varying(64)")
                .contains("CREATE UNIQUE INDEX uq_auth_session_selector")
                .contains("idx_auth_session_user_family")
                .contains("idx_auth_session_expired");
    }

    private static String normalizedResource(String name) throws Exception {
        try (InputStream stream = DatabaseBaselineConsistencyTest.class.getClassLoader()
                .getResourceAsStream(name)) {
            assertThat(stream).as("classpath resource %s", name).isNotNull();
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8)
                    .replace("\r\n", "\n")
                    .strip();
        }
    }
}
