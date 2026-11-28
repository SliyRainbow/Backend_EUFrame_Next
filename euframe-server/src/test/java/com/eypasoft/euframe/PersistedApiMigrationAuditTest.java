package com.eypasoft.euframe;

import com.eypasoft.euframe.testsupport.PostgresTestImage;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

import java.nio.file.Path;
import static org.assertj.core.api.Assertions.assertThat;

/** Explicit local snapshot audit in an isolated database; never connects to the source database. */
@EnabledIfSystemProperty(named = "euframe.audit.dump", matches = ".+")
class PersistedApiMigrationAuditTest {
    @Test
    void storedApiAddressesAndDatabaseParsersUseTheCanonicalMediaContractAfterUpgrade() throws Exception {
        Path dump = Path.of(System.getProperty("euframe.audit.dump")).toAbsolutePath();
        try (var database = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            database.start();
            database.copyFileToContainer(MountableFile.forHostPath(dump), "/tmp/audit.dump");
            var restore = database.execInContainer("pg_restore", "--no-owner", "--no-privileges", "--exit-on-error",
                    "-U", database.getUsername(), "-d", database.getDatabaseName(), "/tmp/audit.dump");
            assertThat(restore.getExitCode()).as("snapshot restoration").isZero();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            Flyway.configure().dataSource(source).load().migrate();
            var jdbc = new JdbcTemplate(source);
            var columns = jdbc.queryForList("""
                    SELECT n.nspname AS schema_name,c.relname AS table_name,a.attname AS column_name
                    FROM pg_attribute a JOIN pg_class c ON c.oid=a.attrelid JOIN pg_namespace n ON n.oid=c.relnamespace
                    WHERE n.nspname IN ('identity','content','forum','commerce','interaction','theme','decoration','system',
                        'message','recommendation','ledger') AND c.relkind='r' AND a.attnum>0 AND NOT a.attisdropped
                    AND a.atttypid IN ('text'::regtype,'varchar'::regtype,'jsonb'::regtype,'json'::regtype,
                        'text[]'::regtype,'varchar[]'::regtype)
                    """);
            int checked = 0;
            for (var column : columns) {
                String table = quote(column.get("schema_name")) + "." + quote(column.get("table_name"));
                String field = quote(column.get("column_name"));
                long count = jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE " + field + "::text LIKE ?",
                        Long.class, "%/api/content/media-assets/%");
                assertThat(count).as("old media references in %s.%s", table, field).isZero();
                checked++;
            }
            assertThat(jdbc.queryForObject("""
                    SELECT count(*) FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
                    WHERE n.nspname IN ('content','commerce','system') AND p.prokind='f'
                    AND pg_get_functiondef(p.oid) LIKE '%/api/content/media-assets/%'
                    """, Integer.class)).isZero();
            System.out.println("ISOLATED_API_ADDRESS_AUDIT columns=" + checked + " oldMediaReferences=0");
        }
    }

    private static String quote(Object value) { return "\"" + value.toString().replace("\"", "\"\"") + "\""; }
}
