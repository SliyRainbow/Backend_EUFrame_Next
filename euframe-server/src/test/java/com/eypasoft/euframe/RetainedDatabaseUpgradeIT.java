package com.eypasoft.euframe;

import com.eypasoft.euframe.testsupport.PostgresTestImage;

import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.images.builder.Transferable;

import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Explicit local rehearsal, excluded from ordinary builds (*IT).
 * The retained database is accessed ONLY by a read-only pg_dump.
 * All Flyway calls, including any history correction, target the disposable copy.
 */
class RetainedDatabaseUpgradeIT {
    @Test void rehearseUpgradeOnAnIsolatedCopy() throws Exception {
        String container = required("euframe.audit.source-container");
        String database = required("euframe.audit.source-database");
        String username = required("euframe.audit.source-user");
        var errors = Files.createTempFile("euframe-readonly-dump-", ".log");
        byte[] dump;
        try {
            var process = new ProcessBuilder("docker", "exec", "-e",
                    "PGOPTIONS=-c default_transaction_read_only=on -c statement_timeout=120000",
                    container, "pg_dump", "-U", username, "-d", database,
                    "--format=custom", "--no-owner", "--no-privileges")
                    .redirectError(errors.toFile()).start();
            dump = process.getInputStream().readAllBytes();
            assertThat(process.waitFor()).as("read-only pg_dump exit status").isZero();
        } finally {
            Files.deleteIfExists(errors);
        }
        assertThat(dump.length).isGreaterThan(0);
        try (var copy = new PostgreSQLContainer<>(PostgresTestImage.NAME)
                .withDatabaseName("euframe_upgrade_rehearsal")
                .withUsername("upgrade_rehearsal")
                .withPassword(UUID.randomUUID().toString())
                .withCreateContainerCmdModifier(command -> command.getHostConfig().withPortBindings(
                        new PortBinding(Ports.Binding.bindIpAndPort("127.0.0.1", 0), new ExposedPort(5432))))) {
            copy.start();
            copy.copyFileToContainer(Transferable.of(dump), "/tmp/retained.dump");
            var restored = copy.execInContainer("pg_restore", "-U", copy.getUsername(), "-d", copy.getDatabaseName(),
                    "--exit-on-error", "--no-owner", "--no-privileges", "/tmp/retained.dump");
            assertThat(restored.getExitCode()).as("restore into disposable database").isZero();
            var source = new DriverManagerDataSource(copy.getJdbcUrl(), copy.getUsername(), copy.getPassword());
            var jdbc = new JdbcTemplate(source);
            assertThat(jdbc.queryForObject("SELECT current_database()", String.class))
                    .isEqualTo("euframe_upgrade_rehearsal").isNotEqualTo(database);
            Map<String, Long> before = contentCounts(jdbc);
            assertThat(before.get("content.article")).isPositive();
            Flyway flyway = Flyway.configure().dataSource(source).ignoreMigrationPatterns("*:pending").load();
            var validation = flyway.validateWithResult();
            if (!validation.validationSuccessful) {
                // Known local anomaly: only V41 has checksum 0. Never repair an
                // arbitrary mismatch merely to get the rehearsal to pass.
                assertThat(validation.invalidMigrations).hasSize(1);
                assertThat(validation.invalidMigrations.getFirst().version).isEqualTo("41");
                assertThat(jdbc.queryForObject(
                        "SELECT checksum FROM public.flyway_schema_history WHERE version='41'", Integer.class)).isZero();
                jdbc.execute("CREATE DATABASE v41_reference");
                var reference = new DriverManagerDataSource(
                        copy.getJdbcUrl().replace("/euframe_upgrade_rehearsal", "/v41_reference"),
                        copy.getUsername(), copy.getPassword());
                Flyway.configure().dataSource(reference).target("41").load().migrate();
                assertThat(authSchema(jdbc)).isEqualTo(authSchema(new JdbcTemplate(reference)));
                flyway.repair(); // Only the disposable copy; the real database never gets a JDBC connection.
            }
            flyway.migrate();
            assertThat(Flyway.configure().dataSource(source).load().validateWithResult().validationSuccessful).isTrue();
            assertThat(contentCounts(jdbc)).isEqualTo(before);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM content.contributor", Long.class)).isZero();
            long sourceCredits = jdbc.queryForObject("""
                    SELECT count(*) FROM (
                        SELECT album_artist AS raw FROM content.music_article
                        UNION ALL SELECT artist FROM content.music_track
                        UNION ALL SELECT developer FROM content.game_article
                    ) sources
                    WHERE length(btrim(regexp_replace(coalesce(raw, ''), '\\s+', ' ', 'g'))) > 0
                    """, Long.class);
            long projected = jdbc.queryForObject("""
                    SELECT (SELECT count(*) FROM content.article_credit WHERE source_field <> 'MANUAL')
                         + (SELECT count(*) FROM content.track_credit WHERE source_field <> 'MANUAL')
                    """, Long.class);
            assertThat(projected).isEqualTo(sourceCredits);
            System.out.printf("Isolated retained-data upgrade passed: %s; source credit occurrences=%d; latest=%s%n",
                    before, projected, flyway.info().current().getVersion());
        }
    }

    private static Map<String, Long> contentCounts(JdbcTemplate jdbc) {
        var counts = new LinkedHashMap<String, Long>();
        for (String table : List.of("identity.user_account", "content.article", "content.video_episode",
                "content.video_subtitle", "content.music_track", "content.music_lyrics",
                "content.gallery_image", "content.game_package", "content.media_asset")) {
            counts.put(table, jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class));
        }
        return counts;
    }

    private static Map<String, Object> authSchema(JdbcTemplate jdbc) {
        return Map.of(
                "columns", jdbc.queryForList("""
                        SELECT column_name, data_type, is_nullable, column_default, is_identity, identity_generation
                        FROM information_schema.columns
                        WHERE table_schema='identity' AND table_name='auth_session' ORDER BY ordinal_position
                        """),
                "constraints", jdbc.queryForList("""
                        SELECT conname, pg_get_constraintdef(oid) AS definition FROM pg_constraint
                        WHERE conrelid='identity.auth_session'::regclass ORDER BY conname
                        """),
                "indexes", jdbc.queryForList("""
                        SELECT indexname,indexdef FROM pg_indexes
                        WHERE schemaname='identity' AND tablename='auth_session' ORDER BY indexname
                        """));
    }

    private static String required(String key) {
        String value = System.getProperty(key);
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Explicit property required: " + key);
        return value;
    }
}
