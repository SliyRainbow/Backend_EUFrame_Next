package com.eypasoft.euframe;

import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Testcontainers 的集成 schema 是正式迁移结果的结构与种子数据快照。
 * 完整迁移可执行性由 DatabaseMigrationTest 在空库与 pre-Flyway 数据库上验证；
 * 本测试守住上传结构与后续字段演进、媒体目录索引和创作者查询索引，防止测试 schema 漂移。
 */
class DatabaseBaselineConsistencyTest {

    @Test
    void productionMigrationsMatchIntegrationSchema() throws Exception {
        String multipart = normalizedResource("db/migration/V7__object_storage_multipart.sql");
        String mediaCatalogIndex = normalizedResource("db/migration/V8__media_asset_catalog_ready_index.sql");
        String creatorDashboardIndex = normalizedResource("db/migration/V9__creator_dashboard_index.sql");
        String uploadIdExpansion = normalizedResource("db/migration/V100__provider_multipart_upload_id_text.sql");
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
        assertThat(uploadIdExpansion)
                .contains("ALTER TABLE content.media_upload_session ALTER COLUMN provider_upload_id TYPE text");
        assertThat(tableDefinition(integrationSchema, "content.media_upload_session"))
                .as("V100 preserves opaque provider upload IDs longer than 255 characters")
                .contains("provider_upload_id text")
                .doesNotContain("provider_upload_id character varying(255)");
        assertThat(integrationSchema)
                .contains("CREATE TABLE content.media_upload_part")
                .contains("upload_strategy character varying(32)")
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
        // V42 的公开搜索投影列。快照现在由 pg_dump 从迁移结果重建，新增列会渲染进 CREATE TABLE，
        // 不会留下 ALTER 语句——所以断言列定义本身，而不是某条特定语句。
        assertThat(tableDefinition(integrationSchema, "forum.topic"))
                .as("V42 给 forum.topic 加的搜索投影列必须出现在集成快照里")
                .contains("search_text text DEFAULT ''::text NOT NULL");
    }

    /** 取出 {@code CREATE TABLE <name> (...)} 的列定义块，用于把断言限定在某一张表上。 */
    private static String tableDefinition(String schema, String qualifiedTable) {
        String header = "CREATE TABLE " + qualifiedTable + " (";
        int start = schema.indexOf(header);
        assertThat(start).as("快照里应有 %s", header).isNotNegative();
        int end = schema.indexOf("\n);", start);
        assertThat(end).as("%s 的定义应当闭合", qualifiedTable).isNotNegative();
        return schema.substring(start, end);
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
