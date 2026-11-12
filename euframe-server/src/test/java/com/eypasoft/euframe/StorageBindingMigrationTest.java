package com.eypasoft.euframe;

import com.eypasoft.euframe.testsupport.PostgresTestImage;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;

class StorageBindingMigrationTest {
    @Test
    void existingAssetAndSessionBindingsAreLockedWhileUnusedLocationsRemainEditable() {
        try (var postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            var source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            Flyway.configure().dataSource(source).target("119").load().migrate();
            var jdbc = new JdbcTemplate(source);
            jdbc.update("""
                    INSERT INTO identity.user_account(id,username,password,role,status,created_at,updated_at)
                    VALUES (99480,'storage-binding-before','x','USER',1,now(),now())
                    """);
            for (String code : java.util.List.of("binding-asset", "binding-session", "binding-unused")) {
                jdbc.update("""
                        INSERT INTO system.storage_location(location_code,display_name,provider_kind,delivery_mode,settings_json)
                        VALUES (?,?,'local','application-stream','{}')
                        """, code, code);
            }
            jdbc.update("""
                    INSERT INTO content.media_asset(id,owner_id,storage_location_code,bucket_name,storage_key,media_kind,
                                                    mime_type,byte_size,sha256,status)
                    VALUES (99480,99480,'binding-asset','','probe/image.png','IMAGE','image/png',0,repeat('0',64),'READY')
                    """);
            jdbc.update("""
                    INSERT INTO content.media_upload_session(session_id,owner_id,storage_location_code,storage_key,
                            original_filename,media_kind,expected_mime_type,expected_size,expires_at)
                    VALUES ('00000000-0000-0000-0000-000000099480',99480,'binding-session','probe/session.png',
                            'image.png','IMAGE','image/png',1,now()+interval '1 day')
                    """);
            var assets = jdbc.queryForList("SELECT * FROM content.media_asset WHERE id=99480");
            var sessions = jdbc.queryForList("SELECT * FROM content.media_upload_session WHERE owner_id=99480");
            var flyway = Flyway.configure().dataSource(source).load();
            flyway.migrate();
            assertThat(jdbc.queryForList("SELECT location_code FROM system.storage_location WHERE binding_locked_at IS NOT NULL",
                    String.class)).contains("binding-asset", "binding-session").doesNotContain("binding-unused");
            assertThat(jdbc.queryForList("SELECT * FROM content.media_asset WHERE id=99480")).isEqualTo(assets);
            assertThat(jdbc.queryForList("SELECT * FROM content.media_upload_session WHERE owner_id=99480")).isEqualTo(sessions);
            assertThat(flyway.migrate().migrationsExecuted).isZero();
        }
    }
}
