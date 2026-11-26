package com.eypasoft.euframe;

import com.eypasoft.euframe.testsupport.PostgresTestImage;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;

import static org.assertj.core.api.Assertions.assertThat;

class DatabaseMigrationTest {
    private static final DockerImageName POSTGRES_IMAGE = DockerImageName.parse(PostgresTestImage.NAME);

    @Test
    void migrationsSupportEmptyAndPreFlywayDatabases() throws Exception {
        try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(POSTGRES_IMAGE)
                .withDatabaseName("empty_installation")
                .withUsername("euframe_test")
                .withPassword("euframe_test")) {
            postgres.start();

            migrate(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            assertHardened(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            assertModernSchema(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword(), 0);
            assertForeignKeyIndexDetection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());

            assertThat(postgres.execInContainer(
                    "createdb", "-U", postgres.getUsername(), "legacy_installation").getExitCode())
                    .isZero();
            postgres.copyFileToContainer(
                    MountableFile.forClasspathResource("db/migration/V1__baseline_schema.sql"),
                    "/tmp/V1__baseline_schema.sql");
            assertThat(postgres.execInContainer(
                    "psql", "-v", "ON_ERROR_STOP=1", "-U", postgres.getUsername(),
                    "-d", "legacy_installation", "-f", "/tmp/V1__baseline_schema.sql").getExitCode())
                    .isZero();

            String legacyUrl = jdbcUrl(postgres, "legacy_installation");
            seedLegacyPublicTables(legacyUrl, postgres.getUsername(), postgres.getPassword());
            migrate(legacyUrl, postgres.getUsername(), postgres.getPassword());
            assertHardened(legacyUrl, postgres.getUsername(), postgres.getPassword());
            assertModernSchema(legacyUrl, postgres.getUsername(), postgres.getPassword(), 1);
        }
    }

    private static void migrate(String url, String username, String password) {
        Flyway flyway = Flyway.configure()
                .dataSource(url, username, password)
                .locations("classpath:db/migration")
                .defaultSchema("public")
                .schemas("public", "collection", "content", "growth", "identity",
                        "interaction", "ledger", "message")
                .validateMigrationNaming(true)
                .validateOnMigrate(true)
                .baselineOnMigrate(true)
                .baselineVersion(MigrationVersion.fromVersion("1"))
                .load();

        flyway.migrate();
        // 断言"全部迁移都已应用"而不是写死版本号，避免每加一个迁移就过期一次
        var migrations = flyway.info().all();
        assertThat(flyway.info().current().getVersion())
                .isEqualTo(migrations[migrations.length - 1].getVersion());
        assertThat(flyway.info().pending()).isEmpty();
    }

    private static void seedLegacyPublicTables(String url, String username, String password) throws Exception {
        try (Connection connection = DriverManager.getConnection(url, username, password);
             Statement statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE public.sys_config (
                        config_key varchar(255) NOT NULL,
                        config_name varchar(255),
                        config_value text,
                        description varchar(255)
                    );
                    INSERT INTO public.sys_config
                        (config_key, config_name, config_value, description)
                    VALUES ('site_basic', 'Site settings', '{"siteName":"Legacy"}', 'migration test');

                    CREATE TABLE public.sys_theme (
                        id varchar(64) NOT NULL,
                        allow_fork boolean DEFAULT true,
                        author varchar(100),
                        create_time bigint,
                        description varchar(500),
                        fork_from_id varchar(64),
                        is_public boolean DEFAULT false,
                        name varchar(100) NOT NULL,
                        preview_color varchar(32),
                        status integer DEFAULT 1,
                        tokens_json text,
                        update_time bigint,
                        author_id bigint
                    );
                    INSERT INTO public.sys_theme
                        (id, name, tokens_json, create_time, update_time)
                    VALUES ('legacy-theme', 'Legacy theme', '{}', 1, 1);

                    CREATE TABLE public.tb_resource (id bigint);
                    CREATE SCHEMA legacy_stage;
                    CREATE TABLE legacy_stage.import_probe (id integer PRIMARY KEY);
                    INSERT INTO legacy_stage.import_probe VALUES (1);
                    """);
        }
    }

    private static void assertModernSchema(
            String url, String username, String password, long migratedConfigurationCount
    ) throws Exception {
        try (Connection connection = DriverManager.getConnection(url, username, password);
             Statement statement = connection.createStatement()) {
            assertThat(singleLong(statement, """
                    SELECT count(*)
                    FROM pg_tables
                    WHERE schemaname = 'public'
                      AND tablename <> 'flyway_schema_history'
                    """)).isZero();
            assertThat(singleLong(statement, """
                    SELECT count(*)
                    FROM pg_namespace
                    WHERE nspname = 'legacy_stage'
                    """)).isZero();
            assertThat(singleLong(statement, """
                    SELECT count(*)
                    FROM pg_tables
                    WHERE (schemaname, tablename) IN (
                        ('system', 'configuration'),
                        ('system', 'storage_location'),
                        ('message', 'chat_message'),
                        ('identity', 'user_follow')
                    )
                    """)).isEqualTo(4);
            // 老站的主题表 V4 搬进了 system.theme，V94 改由用户自己做主题（theme.user_theme）后删掉了
            assertThat(singleLong(statement, "SELECT count(*) FROM pg_tables WHERE (schemaname, tablename) = ('system', 'theme')"))
                    .isZero();
            // Fresh installations only have the generic local location, not an imported site's R2 bucket.
            assertThat(singleLong(statement, "SELECT count(*) FROM system.storage_location"))
                    .isEqualTo(1);
            assertThat(singleLong(statement, "SELECT count(*) FROM system.configuration"))
                    .isEqualTo(migratedConfigurationCount);
            assertThat(singleLong(statement, """
                    SELECT count(*)
                    FROM information_schema.columns
                    WHERE (table_schema, table_name, column_name) IN (
                        ('identity', 'user_account', 'created_at'),
                        ('identity', 'user_account', 'updated_at'),
                        ('identity', 'user_follow', 'created_at'),
                        ('growth', 'experience_entry', 'created_at'),
                        ('growth', 'reward_fact', 'created_at'),
                        ('growth', 'sign_in_record', 'created_at'),
                        ('growth', 'sign_in_state', 'updated_at'),
                        ('growth', 'user_growth_account', 'updated_at'),
                        ('ledger', 'user_wallet', 'updated_at'),
                        ('ledger', 'wallet_entry', 'created_at'),
                        ('message', 'chat_message', 'created_at'),
                        ('theme', 'user_theme', 'created_at'),
                        ('theme', 'user_theme', 'updated_at')
                    )
                      AND data_type = 'timestamp with time zone'
                    """)).isEqualTo(13);
            assertThat(singleLong(statement, """
                    SELECT count(*)
                    FROM information_schema.columns
                    WHERE (table_schema, table_name, column_name) IN (
                        ('identity', 'user_follow', 'create_time')
                    )
                    """)).isZero();
            assertThat(singleLong(statement, """
                    SELECT count(*)
                    FROM pg_constraint
                    WHERE conname IN (
                        'pk_configuration', 'pk_chat_message', 'pk_user_follow',
                        'fk_chat_message_sender', 'fk_chat_message_receiver',
                        'fk_user_follow_follower', 'fk_user_follow_following'
                    )
                    """)).isEqualTo(7);
        }
    }

    private static long missingForeignKeyIndexes(Statement statement) throws Exception {
        return singleLong(statement, """
                SELECT count(*) FROM pg_constraint c
                WHERE c.contype = 'f' AND NOT EXISTS (
                    SELECT 1 FROM pg_index i
                    WHERE i.indrelid = c.conrelid AND i.indisvalid AND i.indisready
                      AND (
                          (i.indkey::smallint[])[0:cardinality(c.conkey)-1] = c.conkey
                          OR (i.indisunique AND i.indpred IS NULL AND i.indexprs IS NULL
                              AND i.indnkeyatts <= cardinality(c.conkey)
                              AND (i.indkey::smallint[])[0:i.indnkeyatts-1] <@ c.conkey)
                      )
                )
                """);
    }

    private static void assertForeignKeyIndexDetection(String url, String username, String password) throws Exception {
        try (Connection connection = DriverManager.getConnection(url, username, password);
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE public.index_probe_parent(id bigint, kind text, PRIMARY KEY(id,kind))");
            statement.execute("CREATE TABLE public.index_probe_child(id bigint, kind text,"
                    + " FOREIGN KEY(id,kind) REFERENCES public.index_probe_parent(id,kind))");
            assertThat(missingForeignKeyIndexes(statement)).isEqualTo(1);
            statement.execute("CREATE UNIQUE INDEX index_probe_unique ON public.index_probe_child(id)");
            assertThat(missingForeignKeyIndexes(statement)).isZero();
            statement.execute("DROP TABLE public.index_probe_child,public.index_probe_parent");
        }
    }

    private static void assertHardened(String url, String username, String password) throws Exception {
        try (Connection connection = DriverManager.getConnection(url, username, password);
             Statement statement = connection.createStatement()) {
            assertThat(missingForeignKeyIndexes(statement)).isZero();
            assertThat(singleLong(statement, """
                    SELECT count(*)
                    FROM pg_indexes
                    WHERE schemaname = 'growth'
                      AND tablename = 'sign_in_record'
                      AND indexdef LIKE '%(user_id, sign_in_date)%'
                    """)).isEqualTo(1);
            assertThat(singleString(statement, """
                    SELECT confdeltype::text
                    FROM pg_constraint
                    WHERE conname = 'fk_article_command_article'
                    """)).isEqualTo("r");
            assertThat(singleLong(statement, """
                    SELECT count(*)
                    FROM pg_indexes
                    WHERE schemaname = 'content'
                      AND tablename = 'media_asset'
                      AND indexname = 'idx_media_asset_owner_kind_ready_created'
                      AND indexdef LIKE '%(owner_id, media_kind, created_at DESC, id DESC)%'
                      AND indexdef LIKE '%WHERE ((status)::text = ''READY''::text)%'
                    """)).isEqualTo(1);
            // V41 刷新会话表：唯一 selector、家族撤销与清理路径的索引、轮换/撤销 CHECK。
            assertThat(singleLong(statement, """
                    SELECT count(*)
                    FROM pg_tables
                    WHERE (schemaname, tablename) = ('identity', 'auth_session')
                    """)).isEqualTo(1);
            assertThat(singleLong(statement, """
                    SELECT count(*)
                    FROM pg_indexes
                    WHERE schemaname = 'identity' AND tablename = 'auth_session'
                      AND indexname IN ('uq_auth_session_selector',
                                        'idx_auth_session_user_family',
                                        'idx_auth_session_expired',
                                        'idx_auth_session_replaced_by')
                    """)).isEqualTo(4);
            assertThat(singleLong(statement, """
                    SELECT count(*)
                    FROM pg_constraint
                    WHERE conrelid = 'identity.auth_session'::regclass
                      AND contype = 'c'
                      AND conname IN ('ck_auth_session_rotation', 'ck_auth_session_revocation')
                    """)).isEqualTo(2);
            assertThat(singleLong(statement, """
                    SELECT count(*)
                    FROM pg_constraint
                    WHERE conrelid = 'identity.auth_session'::regclass
                      AND contype = 'f'
                      AND conname IN ('fk_auth_session_user', 'fk_auth_session_replaced_by')
                    """)).isEqualTo(2);
        }
    }

    private static long singleLong(Statement statement, String sql) throws Exception {
        try (ResultSet result = statement.executeQuery(sql)) {
            assertThat(result.next()).isTrue();
            return result.getLong(1);
        }
    }

    private static String singleString(Statement statement, String sql) throws Exception {
        try (ResultSet result = statement.executeQuery(sql)) {
            assertThat(result.next()).isTrue();
            return result.getString(1);
        }
    }

    private static String jdbcUrl(PostgreSQLContainer<?> postgres, String database) {
        return "jdbc:postgresql://" + postgres.getHost() + ':' + postgres.getMappedPort(5432) + '/' + database;
    }
}
