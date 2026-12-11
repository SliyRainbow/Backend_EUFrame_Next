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
 * 验证 V144 迁移将历史游戏作品下未嵌入正文且无受限下载门禁的遗留视频附件升格为 {@code PROMOTION} 角色，
 * 保持「宣传视频在前、实机截图在后」的连续序号，并保护受限或非游戏附件不受影响。
 */
class PromoteLegacyGameShowcaseVideosMigrationTest {

    @Test
    void promotesEligibleLegacyGameVideosBeforeExistingScreenshotsAndPreservesRestrictedOnes() throws Exception {
        try (var postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            migrate(postgres, "143");
            try (var connection = DriverManager.getConnection(
                    postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                 var sql = connection.createStatement()) {
                sql.execute("""
                        INSERT INTO identity.user_account(id, username, password, role, status, created_at, updated_at)
                        VALUES (99201, 'game-author', 'unused', 'USER', 1, now(), now());

                        INSERT INTO content.media_asset(
                            id, owner_id, storage_location_code, bucket_name, storage_key, original_filename,
                            media_kind, mime_type, byte_size, status
                        ) VALUES
                            (99211, 99201, 's3', 'content', 'g/trailer1.mp4', 'trailer1.mp4', 'VIDEO', 'video/mp4', 1024, 'READY'),
                            (99212, 99201, 's3', 'content', 'g/shot1.png', 'shot1.png', 'IMAGE', 'image/png', 512, 'READY'),
                            (99213, 99201, 's3', 'content', 'g/shot2.png', 'shot2.png', 'IMAGE', 'image/png', 512, 'READY'),
                            (99214, 99201, 's3', 'content', 'g/pass-only.mp4', 'pass-only.mp4', 'VIDEO', 'video/mp4', 1024, 'READY'),
                            (99215, 99201, 's3', 'content', 'g/inline.mp4', 'inline.mp4', 'VIDEO', 'video/mp4', 1024, 'READY'),
                            (99216, 99201, 's3', 'content', 'v/other.mp4', 'other.mp4', 'VIDEO', 'video/mp4', 1024, 'READY');

                        INSERT INTO content.article(
                            id, author_id, article_type, status, visibility, title, summary, body_html,
                            published_at, created_at, updated_at
                        ) VALUES
                            (99201, 99201, 'GAME', 'PUBLISHED', 'PUBLIC', '测试游戏', '',
                             '<p>说明 <video src="/api/v1/media/99215/content"></video></p>', now(), now(), now()),
                            (99202, 99201, 'LITERATURE', 'PUBLISHED', 'PUBLIC', '测试文章', '', '<p>正文</p>', now(), now(), now());

                        INSERT INTO content.game_article(article_id, developer, engine)
                        VALUES (99201, 'Studio', 'Godot');

                        INSERT INTO content.article_asset(article_id, asset_id, asset_role, position, caption) VALUES
                            (99201, 99211, 'ATTACHMENT', 2, '试玩演示'),
                            (99201, 99214, 'ATTACHMENT', 3, '通行证花絮'),
                            (99201, 99215, 'ATTACHMENT', 4, '正文内嵌'),
                            (99201, 99212, 'PROMOTION', 0, '截图一'),
                            (99201, 99213, 'PROMOTION', 1, '截图二'),
                            (99202, 99216, 'ATTACHMENT', 0, '非游戏视频');

                        INSERT INTO content.article_download(article_id, asset_id, policy, position) VALUES
                            (99201, 99211, 'ALLOW', 0),
                            (99201, 99214, 'PASS', 1);
                        """);

                migrate(postgres, "144");

                List<String> promotions = new ArrayList<>();
                try (var rows = sql.executeQuery("""
                        SELECT asset_id, position, caption
                        FROM content.article_asset
                        WHERE article_id = 99201 AND asset_role = 'PROMOTION'
                        ORDER BY position
                        """)) {
                    while (rows.next()) {
                        promotions.add(rows.getLong("asset_id") + ":" + rows.getInt("position") + ":" + rows.getString("caption"));
                    }
                }
                assertThat(promotions).containsExactly(
                        "99211:0:试玩演示",
                        "99212:1:截图一",
                        "99213:2:截图二"
                );

                List<Long> remainingGameAttachments = new ArrayList<>();
                try (var rows = sql.executeQuery("""
                        SELECT asset_id FROM content.article_asset
                        WHERE article_id = 99201 AND asset_role = 'ATTACHMENT'
                        ORDER BY asset_id
                        """)) {
                    while (rows.next()) {
                        remainingGameAttachments.add(rows.getLong("asset_id"));
                    }
                }
                assertThat(remainingGameAttachments).containsExactly(99214L, 99215L);

                try (var rows = sql.executeQuery("""
                        SELECT asset_id FROM content.article_download WHERE article_id = 99201 ORDER BY asset_id
                        """)) {
                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getLong("asset_id")).isEqualTo(99214L);
                    assertThat(rows.next()).isFalse();
                }

                try (var rows = sql.executeQuery("""
                        SELECT asset_role FROM content.article_asset WHERE article_id = 99202 AND asset_id = 99216
                        """)) {
                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getString("asset_role")).isEqualTo("ATTACHMENT");
                }
            }
        }
    }

    private static void migrate(PostgreSQLContainer<?> database, String target) {
        Flyway.configure()
                .dataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword())
                .locations("classpath:db/migration")
                .target(target)
                .load()
                .migrate();
    }
}
