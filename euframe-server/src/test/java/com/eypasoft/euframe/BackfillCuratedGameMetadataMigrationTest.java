package com.eypasoft.euframe;

import com.eypasoft.euframe.testsupport.PostgresTestImage;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;

import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证 V150 迁移在严格匹配作品标题与资源包原始文件名的前提下，
 * 幂等回填游戏开发者、引擎、首发日期、独立发行商署名及安装包目标平台与架构，且不污染合成测试数据或创作者手填值。
 */
class BackfillCuratedGameMetadataMigrationTest {

    @Test
    void backfillsVerifiedGameMetadataPublisherCreditsAndPackagePlatformsWithoutClobbering() throws Exception {
        try (var postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            migrate(postgres, "149");
            try (var connection = DriverManager.getConnection(
                    postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                 var sql = connection.createStatement()) {
                sql.execute("""
                        INSERT INTO identity.user_account(id, username, password, role, status, created_at, updated_at)
                        VALUES (99501, 'game-curator', 'unused', 'USER', 1, now(), now());

                        INSERT INTO content.article(
                            id, author_id, article_type, status, visibility, title, summary, body_html,
                            published_at, created_at, updated_at
                        ) VALUES
                            (169, 99501, 'GAME', 'PUBLISHED', 'PUBLIC',
                             '【轻微性暗示/英语】Get Your Tentacles Off My Waifu!', '', '<p>正文</p>', now(), now(), now()),
                            (771, 99501, 'GAME', 'PUBLISHED', 'PUBLIC',
                             '【22.4.12/生/Html5/冒险】小马宝可梦 Ponymon', '', '<p>正文</p>', now(), now(), now()),
                            (190, 99501, 'GAME', 'PUBLISHED', 'PUBLIC',
                             'Stomping Grounds/ 蹄跺地', '', '<p>正文</p>', now(), now(), now()),
                            (187, 99501, 'GAME', 'PUBLISHED', 'PUBLIC',
                             '【25.12.31/熟/六端/视觉小说】高清马三 Pony Waifu Sim 6.2.2.2', '', '<p>正文</p>', now(), now(), now()),
                            (19, 99501, 'GAME', 'PUBLISHED', 'PUBLIC',
                             '合成夹具同名ID不同标题游戏', '', '<p>不应当命中</p>', now(), now(), now());

                        INSERT INTO content.game_article(article_id, developer, engine, release_date) VALUES
                            (169, NULL, NULL, NULL),
                            (771, 'Vincecho', 'RPG Maker', NULL),
                            (190, 'RaconProbe', NULL, NULL),
                            (187, 'Custom Studio Override', NULL, DATE '2020-01-01'),
                            (19, NULL, NULL, NULL);

                        INSERT INTO content.media_asset(
                            id, owner_id, storage_location_code, bucket_name, storage_key, original_filename,
                            media_kind, mime_type, byte_size, status
                        ) VALUES
                            (5576, 99501, 'r2-primary', 'wordpress', 'uploads/pws-win64.zip',
                             '20260110000135495-高清马三-Pony-Waifu-Sim-Win64-6.2.2.2.zip',
                             'OTHER', 'application/zip', 1024, 'READY'),
                            (99511, 99501, 'r2-primary', 'wordpress', 'uploads/unrelated.zip',
                             'unrelated-fixture.zip',
                             'OTHER', 'application/zip', 1024, 'READY');

                        INSERT INTO content.game_release(id, article_id, position) VALUES
                            (99521, 187, 0),
                            (99522, 19, 0);

                        INSERT INTO content.game_package(
                            id, article_id, release_id, asset_id, platform, architecture, position
                        ) VALUES
                            (8, 187, 99521, 5576, 'OTHER', 'ANY', 0),
                            (1, 19, 99522, 99511, 'OTHER', 'ANY', 0);

                        -- 模拟历史显式主键导入导致自增序列落后于已有记录最大 ID 的场景
                        INSERT INTO content.article_credit(id, article_id, credited_name, role, source_field, position)
                        VALUES (500, 19, 'Explicit Legacy Credit', 'AUTHOR', 'MANUAL', 0);
                        SELECT setval(pg_get_serial_sequence('content.article_credit', 'id'), 1, true);
                        """);

                migrate(postgres, "150");

                List<String> games = new ArrayList<>();
                try (var rows = sql.executeQuery("""
                        SELECT article_id, developer, engine, release_date
                        FROM content.game_article
                        ORDER BY article_id
                        """)) {
                    while (rows.next()) {
                        games.add(rows.getLong("article_id") + "|"
                                + rows.getString("developer") + "|"
                                + rows.getString("engine") + "|"
                                + rows.getString("release_date"));
                    }
                }
                assertThat(games).containsExactly(
                        "19|null|null|null",
                        "169|Flying Realms|Unity|2022-08-22",
                        "187|Custom Studio Override|Unity|2020-01-01",
                        "190|ReconProbe|null|2021-07-08",
                        "771|Vincecho|RPG Maker MZ|2022-04-10"
                );

                List<String> credits = new ArrayList<>();
                try (var rows = sql.executeQuery("""
                        SELECT role, source_field, credited_name
                        FROM content.article_credit
                        WHERE article_id = 169
                        ORDER BY position, id
                        """)) {
                    while (rows.next()) {
                        credits.add(rows.getString("role") + ":"
                                + rows.getString("source_field") + ":"
                                + rows.getString("credited_name"));
                    }
                }
                assertThat(credits).containsExactly(
                        "DEVELOPER:GAME_DEVELOPER:Flying Realms",
                        "PUBLISHER:MANUAL:indie.io"
                );

                List<String> packages = new ArrayList<>();
                try (var rows = sql.executeQuery("""
                        SELECT id, platform, architecture
                        FROM content.game_package
                        ORDER BY id
                        """)) {
                    while (rows.next()) {
                        packages.add(rows.getLong("id") + ":"
                                + rows.getString("platform") + ":"
                                + rows.getString("architecture"));
                    }
                }
                assertThat(packages).containsExactly(
                        "1:OTHER:ANY",
                        "8:WINDOWS:X64"
                );
            }
        }
    }

    private static void migrate(PostgreSQLContainer<?> postgres, String target) {
        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration")
                .target(target)
                .load()
                .migrate();
    }
}
