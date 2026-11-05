package com.eypasoft.euframe;

import com.eypasoft.euframe.testsupport.PostgresTestImage;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class UnifiedS3StorageMigrationTest {
    @Test
    void removesEmptyPlaceholdersAndPreservesConfiguredOrReferencedLocations() {
        try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            var source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            Flyway.configure().dataSource(source).target("100").load().migrate();
            var jdbc = new JdbcTemplate(source);
            jdbc.update("""
                    INSERT INTO identity.user_account(id,username,password,role,status,created_at,updated_at,version,token_version)
                    VALUES (9897101,'s3-migration-owner','x','USER',1,now(),now(),0,0)
                    """);
            for (String code : new String[]{"imported-assets", "imported-sessions", "configured-import"}) {
                jdbc.update("""
                        INSERT INTO system.storage_location(location_code,display_name,provider_kind,delivery_mode,
                            delivery_base_url,settings_json,encrypted_secrets)
                        VALUES (?,?,'r2-binding','worker-gateway','https://files.example.test',
                            '{"bucket":"test-bucket","workerGatewayAudience":"files.example.test"}',?)
                        """, code, code, code.equals("configured-import") ? "v1.sealed-preserve-exactly" : "");
            }
            jdbc.update("""
                    INSERT INTO content.media_asset(id,owner_id,storage_location_code,bucket_name,storage_key,
                        media_kind,mime_type,byte_size,sha256,status)
                    VALUES (9897102,9897101,'imported-assets','test-bucket','uploads/old.png',
                        'IMAGE','image/png',123,repeat('0',64),'READY')
                    """);
            jdbc.update("""
                    INSERT INTO content.media_upload_session(session_id,owner_id,storage_location_code,storage_key,
                        original_filename,media_kind,expected_mime_type,expected_size,status,expires_at)
                    VALUES (?,9897101,'imported-sessions','content/new.png','new.png','IMAGE','image/png',123,
                        'CREATED',now()+interval '1 hour')
                    """, UUID.randomUUID());

            Flyway.configure().dataSource(source).target("101").load().migrate();

            assertThat(jdbc.queryForObject("SELECT count(*) FROM system.storage_location WHERE provider_kind='r2-binding'", Long.class))
                    .isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM system.storage_location WHERE location_code='r2-legacy'", Long.class))
                    .isZero();
            assertThat(jdbc.queryForList("SELECT location_code FROM system.storage_location WHERE provider_kind='s3' ORDER BY 1", String.class))
                    .containsExactly("configured-import", "imported-assets", "imported-sessions");
            assertThat(jdbc.queryForObject(
                    "SELECT encrypted_secrets FROM system.storage_location WHERE location_code='configured-import'", String.class))
                    .isEqualTo("v1.sealed-preserve-exactly");
            assertThat(jdbc.queryForObject(
                    "SELECT settings_json::jsonb->>'bucket' FROM system.storage_location WHERE location_code='imported-assets'", String.class))
                    .isEqualTo("test-bucket");
            assertThat(jdbc.queryForObject("SELECT storage_location_code||'|'||storage_key FROM content.media_asset WHERE id=9897102", String.class))
                    .isEqualTo("imported-assets|uploads/old.png");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM content.media_upload_session WHERE storage_location_code='imported-sessions'", Long.class))
                    .isEqualTo(1);
        }
    }
}
