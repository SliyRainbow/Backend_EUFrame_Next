package com.eypasoft.euframe;

import com.eypasoft.euframe.testsupport.PostgresTestImage;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 集成测试快照必须与正式迁移等价。
 *
 * <p>快照（{@code euframe-integration-schema.sql}）是所有 JDBC 集成测试的建库脚本。它一旦偏离
 * 迁移，整套集成测试验证的就是一个生产中不存在的数据库——而且是<b>静默</b>偏离：测试照样全绿。</p>
 *
 * <p>这不是假想风险。此前快照靠「dev 库 {@code pg_dump --schema-only} + 手工追加迁移片段」维护，
 * 实际长期缺失 9 张表的种子行（默认分类、默认板块、成长规则等），只有 {@code system.cache_revision}
 * 因为追加片段时连 INSERT 一起贴了才碰巧存在。当时守护它的是二十来条手挑字符串断言，
 * 一条都没能发现这件事——因为它们只能证明「写进去的东西在」，证明不了「该有的东西没漏」。</p>
 *
 * <p>所以这里改成结构等价比对：一边跑迁移建库，一边用快照建库，比对两边的列、约束、索引、触发器、
 * 函数和种子行数。加了迁移忘记重新生成快照，这条测试会直接指出差在哪。</p>
 *
 * <p>快照侧刻意走 {@code withInitScript}（与集成测试完全同一条路径），所以像 psql 元命令
 * {@code &#92;restrict} 这类「pg_dump 产出但 JDBC 执行不了」的问题也会在这里暴露，
 * 而不是表现为一大片无关测试的 Container startup failed。</p>
 *
 * @see IntegrationSchemaSnapshotTest 重新生成快照的工具
 */
class IntegrationSchemaMatchesMigrationsTest {

    private static final DockerImageName IMAGE = DockerImageName.parse(PostgresTestImage.NAME);

    @Test
    void theCommittedSnapshotIsStructurallyIdenticalToAFreshMigration() throws Exception {
        try (PostgreSQLContainer<?> migrated = container();
             PostgreSQLContainer<?> fromSnapshot = container().withInitScript("euframe-integration-schema.sql")) {

            migrated.start();
            Flyway.configure()
                    .dataSource(migrated.getJdbcUrl(), migrated.getUsername(), migrated.getPassword())
                    .locations("classpath:db/migration")
                    .schemas("public")
                    .load()
                    .migrate();

            fromSnapshot.start();

            List<String> fromMigrations = inventory(migrated);
            List<String> fromFile = inventory(fromSnapshot);

            List<String> missingFromSnapshot = new ArrayList<>(fromMigrations);
            missingFromSnapshot.removeAll(fromFile);
            List<String> extraInSnapshot = new ArrayList<>(fromFile);
            extraInSnapshot.removeAll(fromMigrations);

            assertThat(missingFromSnapshot)
                    .as("迁移建出来有、快照里没有：快照过期了。重新生成："
                            + "mvn test -pl euframe-server -am -Dtest=IntegrationSchemaSnapshotTest "
                            + "-Deuframe.regen.snapshot=true")
                    .isEmpty();
            assertThat(extraInSnapshot)
                    .as("快照里有、迁移建不出来：快照被手工改过，或者有迁移被删了。同样请重新生成快照")
                    .isEmpty();

            // Prove that identical signatures/row counts cannot hide changed behavior.
            try (var connection = DriverManager.getConnection(fromSnapshot.getJdbcUrl(), fromSnapshot.getUsername(), fromSnapshot.getPassword());
                 var statement = connection.createStatement()) {
                statement.execute("CREATE OR REPLACE FUNCTION system.advance_cache_revision() RETURNS trigger LANGUAGE plpgsql AS 'BEGIN RETURN NULL; END;'");
                statement.execute("UPDATE forum.board SET name=name || '-changed' WHERE id=(SELECT min(id) FROM forum.board)");
            }
            var changed = inventory(fromSnapshot);
            assertThat(changed.stream().filter(line -> line.startsWith("FN  ")).toList())
                    .isNotEqualTo(fromFile.stream().filter(line -> line.startsWith("FN  ")).toList());
            assertThat(changed.stream().filter(line -> line.startsWith("DATA forum.board ")).toList())
                    .isNotEqualTo(fromFile.stream().filter(line -> line.startsWith("DATA forum.board ")).toList());
        }
    }

    private static PostgreSQLContainer<?> container() {
        return new PostgreSQLContainer<>(IMAGE)
                .withDatabaseName("euframe_compare")
                .withUsername("euframe_compare")
                .withPassword("euframe_compare");
    }

    /**
     * 结构与种子数据的可比对清单。
     *
     * <p>用清单而不是文本 diff：{@code pg_dump} 的渲染方式（约束写在表内还是表外、列顺序、空行）
     * 与结构是否等价无关，文本比对会被这些噪声淹没。</p>
     */
    private static List<String> inventory(PostgreSQLContainer<?> postgres) throws Exception {
        List<String> entries = new ArrayList<>();
        try (Connection connection = DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             Statement statement = connection.createStatement()) {

            collect(entries, statement, """
                    SELECT 'COL ' || table_schema || '.' || table_name || '.' || column_name
                           || ' :: ' || data_type
                           || coalesce(' (' || character_maximum_length || ')', '')
                           || ' :: null=' || is_nullable
                           || ' :: identity=' || is_identity
                           || ' :: udt=' || udt_schema || '.' || udt_name
                           || ' :: numeric=' || coalesce(numeric_precision::text,'-') || '/' || coalesce(numeric_scale::text,'-')
                           || ' :: generated=' || is_generated || ':' || coalesce(generation_expression,'-')
                           || ' :: default=' || coalesce(column_default, '-')
                    FROM information_schema.columns
                    WHERE table_schema NOT IN ('pg_catalog', 'information_schema')
                      AND table_name <> 'flyway_schema_history'
                    """);

            collect(entries, statement, """
                    SELECT 'CON ' || n.nspname || '.' || rel.relname || '.' || con.conname
                           || ' :: ' || pg_get_constraintdef(con.oid)
                    FROM pg_constraint con
                    JOIN pg_class rel ON rel.oid = con.conrelid
                    JOIN pg_namespace n ON n.oid = rel.relnamespace
                    WHERE n.nspname NOT IN ('pg_catalog', 'information_schema')
                      AND rel.relname <> 'flyway_schema_history'
                    """, IntegrationSchemaMatchesMigrationsTest::canonicalizeVarcharArrayMembership);

            collect(entries, statement, """
                    SELECT 'IDX ' || indexdef
                    FROM pg_indexes
                    WHERE schemaname NOT IN ('pg_catalog', 'information_schema')
                      AND tablename <> 'flyway_schema_history'
                    """);

            collect(entries, statement, """
                    SELECT 'TRG ' || n.nspname || '.' || c.relname || '.' || t.tgname
                           || ' :: ' || pg_get_triggerdef(t.oid)
                    FROM pg_trigger t
                    JOIN pg_class c ON c.oid = t.tgrelid
                    JOIN pg_namespace n ON n.oid = c.relnamespace
                    WHERE NOT t.tgisinternal AND n.nspname NOT IN ('pg_catalog', 'information_schema')
                    """);

            collect(entries, statement, """
                    SELECT 'FN  ' || pg_get_functiondef(p.oid)
                    FROM pg_proc p
                    JOIN pg_namespace n ON n.oid = p.pronamespace
                    WHERE n.nspname NOT IN ('pg_catalog', 'information_schema') AND p.prokind IN ('f','p')
                    """);

            // Compare stable seed fields too. Build-time timestamps and the cache
            // revision counter can differ because snapshot INSERTs fire triggers.
            for (String table : userTables(statement)) {
                try (ResultSet count = statement.executeQuery("SELECT count(*) FROM " + table)) {
                    count.next();
                    long rows = count.getLong(1);
                    if (rows > 0) entries.add("ROWS " + table + " = " + rows);
                }
                try (var columns = connection.prepareStatement("""
                        SELECT column_name FROM information_schema.columns
                        WHERE table_schema || '.' || table_name=?
                          AND data_type IN ('timestamp with time zone','timestamp without time zone')
                        """)) {
                    columns.setString(1, table);
                    var excluded = new ArrayList<String>();
                    try (var fields = columns.executeQuery()) { while (fields.next()) excluded.add(fields.getString(1)); }
                    if (table.equals("system.cache_revision")) excluded.add("revision");
                    try (var data = connection.prepareStatement("SELECT (to_jsonb(seed) - CAST(? AS text[]))::text FROM " + table + " seed")) {
                        var names = connection.createArrayOf("text", excluded.toArray(String[]::new));
                        try {
                            data.setArray(1, names);
                            try (var rows = data.executeQuery()) { while (rows.next()) entries.add("DATA " + table + " " + rows.getString(1)); }
                        } finally { names.free(); }
                    }
                }
            }
        }
        entries.sort(String::compareTo);
        return entries;
    }

    private static List<String> userTables(Statement statement) throws Exception {
        List<String> tables = new ArrayList<>();
        try (ResultSet result = statement.executeQuery("""
                SELECT n.nspname || '.' || c.relname
                FROM pg_class c
                JOIN pg_namespace n ON n.oid = c.relnamespace
                WHERE c.relkind = 'r'
                  AND n.nspname NOT IN ('pg_catalog', 'information_schema')
                  AND c.relname <> 'flyway_schema_history'
                ORDER BY 1
                """)) {
            while (result.next()) tables.add(result.getString(1));
        }
        return tables;
    }

    private static void collect(List<String> entries, Statement statement, String query) throws Exception {
        collect(entries, statement, query, java.util.function.UnaryOperator.identity());
    }

    private static void collect(List<String> entries, Statement statement, String query,
                                java.util.function.UnaryOperator<String> canonicalize) throws Exception {
        try (ResultSet result = statement.executeQuery(query)) {
            while (result.next()) entries.add(canonicalize.apply(result.getString(1)));
        }
    }

    /**
     * 把 varchar 取值集合判定的两种等价写法归一。
     *
     * <p>{@code CHECK (x IN ('A','B'))} 在直接建库的库里存成
     * {@code (x)::text = ANY ((ARRAY['A'::character varying, ...])::text[])}，
     * 而经过一次 {@code pg_dump} / 重新载入之后，同一个约束会被存成
     * {@code (x)::text = ANY (ARRAY[('A'::character varying)::text, ...])}。</p>
     *
     * <p>两者语义完全相同，差异纯粹是 {@code pg_dump} 的渲染方式。快照天然比迁移库多经历一次
     * 往返，所以不归一的话每条枚举型 CHECK 都会误报。归一只针对这一种写法，不触碰
     * {@code AND}/{@code OR} 结构，因此不会把真实的逻辑差异掩盖掉；列类型本身由 COL 条目单独比对。</p>
     */
    private static String canonicalizeVarcharArrayMembership(String definition) {
        return definition
                .replace("::character varying", "")
                .replaceAll("\\('([^']*)'\\)::text", "'$1'")
                .replaceAll("\\(ARRAY\\[([^\\]]*)\\]\\)::text\\[\\]", "ARRAY[$1]");
    }
}
