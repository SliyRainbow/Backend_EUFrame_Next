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
 * 验证 V148 迁移移除跨作品串稿至游戏宣传区的视频关联、重排剩余宣传素材序号，
 * 并为未填写说明的游戏宣传视频从文件名回填可读标题。
 */
class CleanCrossLinkedLegacyGameVideosMigrationTest {

    @Test
    void removesCrossLinkedEpisodeVideosCompactsPositionsAndBackfillsReadableCaptions() throws Exception {
        try (var postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            migrate(postgres, "147");
            try (var connection = DriverManager.getConnection(
                    postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                 var sql = connection.createStatement()) {
                sql.execute("""
                        INSERT INTO identity.user_account(id, username, password, role, status, created_at, updated_at)
                        VALUES (99301, 'legacy-game-author', 'unused', 'USER', 1, now(), now());

                        INSERT INTO content.media_asset(
                            id, owner_id, storage_location_code, bucket_name, storage_key, original_filename,
                            media_kind, mime_type, byte_size, status
                        ) VALUES
                            (99311, 99301, 's3', 'content', 'g/wrong-ep.mp4',
                             '20260110200733856-无关视频分集.mp4', 'VIDEO', 'video/mp4', 1024, 'READY'),
                            (99312, 99301, 's3', 'content', 'g/real-demo.mp4',
                             '20260325085835641-正式版动画演示.mp4', 'VIDEO', 'video/mp4', 1024, 'READY'),
                            (99313, 99301, 's3', 'content', 'g/booru.webm',
                             '20231203120502187-3155543__safe_artist-colon-demo.webm', 'VIDEO', 'video/webm', 1024, 'READY'),
                            (99314, 99301, 's3', 'content', 'g/shot.png',
                             '20260325081824122-shot.png', 'IMAGE', 'image/png', 512, 'READY');

                        INSERT INTO content.article(
                            id, author_id, article_type, status, visibility, title, summary, body_html,
                            published_at, created_at, updated_at
                        ) VALUES
                            (99301, 99301, 'GAME', 'PUBLISHED', 'PUBLIC', '测试游戏', '', '<p>说明</p>', now(), now(), now()),
                            (99302, 99301, 'VIDEO', 'PUBLISHED', 'PUBLIC', '独立视频作品', '', '<p>正文</p>', now(), now(), now());

                        INSERT INTO content.game_article(article_id, developer, engine)
                        VALUES (99301, 'Studio', 'Godot');

                        INSERT INTO content.video_article(article_id) VALUES (99302);
                        INSERT INTO content.video_episode(article_id, title, video_asset_id, position)
                        VALUES (99302, '第1集', 99311, 0);

                        INSERT INTO content.article_asset(article_id, asset_id, asset_role, position, caption) VALUES
                            (99301, 99311, 'PROMOTION', 0, ''),
                            (99301, 99312, 'PROMOTION', 1, ''),
                            (99301, 99313, 'PROMOTION', 2, ''),
                            (99301, 99314, 'PROMOTION', 3, '实机截图');
                        """);

                migrate(postgres, "148");

                List<String> promotions = new ArrayList<>();
                try (var rows = sql.executeQuery("""
                        SELECT asset_id, position, caption
                        FROM content.article_asset
                        WHERE article_id = 99301 AND asset_role = 'PROMOTION'
                        ORDER BY position
                        """)) {
                    while (rows.next()) {
                        promotions.add(rows.getLong("asset_id") + ":"
                                + rows.getInt("position") + ":" + rows.getString("caption"));
                    }
                }
                assertThat(promotions).containsExactly(
                        "99312:0:正式版动画演示",
                        "99313:1:",
                        "99314:2:实机截图"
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
