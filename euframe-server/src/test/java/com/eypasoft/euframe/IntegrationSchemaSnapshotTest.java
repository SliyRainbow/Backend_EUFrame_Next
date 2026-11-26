package com.eypasoft.euframe;

import com.eypasoft.euframe.testsupport.PostgresTestImage;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 从正式迁移机械复现集成测试用的 schema 快照。
 *
 * <p>快照（{@code euframe-integration-schema.sql}）是所有 JDBC 集成测试的地基。它必须等于
 * 「空库跑完全部 Flyway 迁移」的结果，否则测试验证的是一个生产中不存在的数据库。</p>
 *
 * <p>此前它靠「dev 库 pg_dump --schema-only + 手工追加新迁移片段」维护，有两个失效模式：</p>
 * <ol>
 *   <li><b>只导结构会丢种子行。</b> V43 的
 *       {@code INSERT INTO system.cache_revision VALUES ('content-article'),('content-feed'),('system-config')}
 *       是应用启动的硬前提（{@code RevisionCacheResolver} 缺行即抛
 *       {@code Missing authoritative cache revision}），但 {@code --schema-only} 不会导出它。
 *       旧快照只是碰巧在手工追加片段时连 INSERT 一起贴了进去。</li>
 *   <li><b>dev 库可能偏离迁移。</b> 从开发者本机导出的结构，不保证等于迁移产物。</li>
 * </ol>
 *
 * <p>流程为：空库 → Flyway → 导出结构与种子数据，容器版本统一由 PostgresTestImage 选择，与 Compose 共用版本基线。</p>
 *
 * <p>导出后必须过滤掉两类 {@code pg_dump} 产物，因为 Testcontainers 用<b>纯 JDBC</b> 执行
 * 初始化脚本，不是 psql：{@code &#92;restrict} / {@code &#92;unrestrict} 是 psql 元命令
 * （JDBC 见到反斜杠即语法错），{@code SET transaction_timeout} 是 PG17 才有的 GUC。
 * 前者在 PostgreSQL 16 的较新小版本里同样会产出，所以<b>不能</b>靠「用 16 导出」来回避。</p>
 *
 * <p>（本段刻意用 HTML 实体写反斜杠：Java 的 Unicode 转义在注释里也会被预处理，
 * 源码中出现 {@code &#92;u} 会直接编译失败。）</p>
 *
 * <p>用法（加了迁移之后）：</p>
 * <pre>mvn test -pl euframe-server -am -Dtest=IntegrationSchemaSnapshotTest -Deuframe.regen.snapshot=true</pre>
 *
 * <p>平时不运行——它会改写工作区文件，不该在常规构建里发生。改写后请提交快照，并跑一次完整
 * {@code verify} 确认集成套件仍然通过。</p>
 */
@EnabledIfSystemProperty(named = "euframe.regen.snapshot", matches = "true",
        disabledReason = "改写工作区文件的工具，只在新增迁移后手动运行")
class IntegrationSchemaSnapshotTest {

    private static final DockerImageName IMAGE = DockerImageName.parse(PostgresTestImage.NAME);
    private static final Path TARGET =
            Path.of("..", "euframe-testkit", "src", "main", "resources", "euframe-integration-schema.sql");

    private static final String HEADER = """
            --
            -- EUFrame 集成测试用的 schema 快照（结构 + 迁移播下的种子行）。
            --
            -- 由 IntegrationSchemaSnapshotTest 从空库跑完全部 Flyway 迁移后导出，不是从 dev 库导的。
            -- **加了迁移就要重新生成这个文件**，否则集成测试会报 relation/column does not exist，
            -- 或者缺少像 system.cache_revision 这样的启动必需行。
            --
            -- 重新生成：
            --   mvn test -pl euframe-server -am -Dtest=IntegrationSchemaSnapshotTest -Deuframe.regen.snapshot=true
            --
            -- 不要手工编辑本文件，也不要手工追加迁移片段——那正是它曾经丢掉种子行的原因。
            --

            """;

    @Test
    void regenerateSnapshotFromMigrations() throws Exception {
        try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(IMAGE)
                .withDatabaseName("euframe_snapshot")
                .withUsername("euframe_snapshot")
                .withPassword("euframe_snapshot")) {
            postgres.start();

            Flyway.configure()
                    .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                    .locations("classpath:db/migration")
                    .schemas("public")
                    .load()
                    .migrate();

            List<String> seeded = tablesWithRows(postgres);
            assertThat(seeded)
                    .as("迁移应当播下缓存版本行，否则应用启动即失败")
                    .contains("system.cache_revision");

            String dump = HEADER + dumpSchema(postgres) + "\n" + dumpSeedData(postgres, seeded);

            // 自检：Testcontainers 用纯 JDBC 执行本文件，任何 psql 元命令都会让容器启动失败，
            // 而那表现为一大片无关测试「Container startup failed」，排查成本很高。
            assertThat(dump.lines().filter(line -> line.startsWith("\\")).toList())
                    .as("快照不得含 psql 元命令（JDBC 执行不了反斜杠指令）")
                    .isEmpty();

            Files.writeString(TARGET, dump, StandardCharsets.UTF_8);

            System.out.printf("快照已重建：%d 行，含 %d 张表的种子数据 %s%n",
                    dump.lines().count(), seeded.size(), seeded);
        }
    }

    /** 空库迁移完还有行的表，就是迁移播下的种子——必须随结构一起进快照。 */
    private static List<String> tablesWithRows(PostgreSQLContainer<?> postgres) throws Exception {
        List<String> candidates = new ArrayList<>();
        try (Connection connection = DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             Statement statement = connection.createStatement()) {
            try (ResultSet tables = statement.executeQuery("""
                    SELECT n.nspname, c.relname
                    FROM pg_class c
                    JOIN pg_namespace n ON n.oid = c.relnamespace
                    WHERE c.relkind = 'r'
                      AND n.nspname NOT IN ('pg_catalog', 'information_schema')
                      AND c.relname <> 'flyway_schema_history'
                    ORDER BY 1, 2
                    """)) {
                while (tables.next()) candidates.add(tables.getString(1) + "." + tables.getString(2));
            }
            List<String> seeded = new ArrayList<>();
            for (String table : candidates) {
                try (ResultSet any = statement.executeQuery("SELECT 1 FROM " + table + " LIMIT 1")) {
                    if (any.next()) seeded.add(table);
                }
            }
            return seeded;
        }
    }

    private static String dumpSchema(PostgreSQLContainer<?> postgres) throws Exception {
        return runInContainer(postgres, "pg_dump", "--schema-only", "--no-owner", "--no-privileges",
                "--exclude-table=public.flyway_schema_history",
                "-U", postgres.getUsername(), "-d", postgres.getDatabaseName());
    }

    private static String dumpSeedData(PostgreSQLContainer<?> postgres, List<String> seeded) throws Exception {
        List<String> command = new ArrayList<>(List.of("pg_dump", "--data-only", "--no-owner", "--no-privileges",
                "--column-inserts", "-U", postgres.getUsername(), "-d", postgres.getDatabaseName()));
        seeded.forEach(table -> command.add("--table=" + table));
        // --column-inserts 而不是 COPY：迁移之间插入顺序可能变，逐行 INSERT 的 diff 可读，
        // 且 Testcontainers 用 JDBC 逐语句执行脚本，COPY ... FROM stdin 在那里不可用。
        return "--\n-- 迁移播下的种子行（空库迁移后仍有数据的表）\n--\n\n"
                + runInContainer(postgres, command.toArray(String[]::new));
    }

    private static String runInContainer(PostgreSQLContainer<?> postgres, String... command) throws Exception {
        var result = postgres.execInContainer(command);
        if (result.getExitCode() != 0) {
            throw new IOException("pg_dump 失败（exit " + result.getExitCode() + "）：" + result.getStderr());
        }
        return stripNonJdbcDirectives(result.getStdout());
    }

    /** JDBC 执行不了的 pg_dump 产物，见类注释。 */
    private static final List<String> NON_JDBC_PREFIXES =
            List.of("\\restrict", "\\unrestrict", "SET transaction_timeout");

    private static String stripNonJdbcDirectives(String dump) {
        return dump.lines()
                .filter(line -> NON_JDBC_PREFIXES.stream().noneMatch(line::startsWith))
                .collect(java.util.stream.Collectors.joining("\n", "", "\n"));
    }
}
