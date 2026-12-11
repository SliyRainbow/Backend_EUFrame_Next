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
 * 验证 V151 迁移在严格匹配 r2-primary 对象键与音视频类型的约束下，
 * 幂等回填媒体资产的毫秒播放时长与文件字节大小，并同步关联的视频剧集与音乐曲目时长，且不覆盖已有有效元数据或合成测试夹具。
 */
class BackfillLegacyMediaDurationsMigrationTest {

    @Test
    void backfillsLegacyAudioVideoDurationsAndByteSizesAndSyncsEpisodesAndTracks() throws Exception {
        try (var postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            migrate(postgres, "150");
            try (var connection = DriverManager.getConnection(
                    postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                 var sql = connection.createStatement()) {
                sql.execute("""
                        INSERT INTO identity.user_account(id, username, password, role, status, created_at, updated_at)
                        VALUES (99601, 'media-curator', 'unused', 'USER', 1, now(), now());

                        INSERT INTO content.media_asset(
                            id, owner_id, storage_location_code, bucket_name, storage_key, original_filename,
                            media_kind, mime_type, byte_size, duration_ms, status
                        ) VALUES
                            (99611, 99601, 'r2-primary', 'eypabucket',
                             'uploads/2023/10/20231012131559604-20231004230310488-4everfreebrony-House-of-Glass-2017.flac',
                             'House-of-Glass-2017.flac', 'AUDIO', 'audio/flac', 0, NULL, 'READY'),
                            (99612, 99601, 'r2-primary', 'eypabucket',
                             'uploads/2026/03/20260326022805722-试玩.mp4',
                             '试玩.mp4', 'VIDEO', 'video/mp4', 0, NULL, 'READY'),
                            (99613, 99601, 'r2-primary', 'wordpress',
                             'uploads/2026/03/20260326022805722-试玩.mp4',
                             '试玩-override.mp4', 'VIDEO', 'video/mp4', 12345, 999000, 'READY'),
                            (99614, 99601, 'r2-primary', 'eypabucket',
                             'uploads/synthetic-fixture.mp4',
                             'synthetic-fixture.mp4', 'VIDEO', 'video/mp4', 0, NULL, 'READY');

                        INSERT INTO content.article(
                            id, author_id, article_type, status, visibility, title, summary, body_html,
                            published_at, created_at, updated_at
                        ) VALUES
                            (99621, 99601, 'MUSIC', 'PUBLISHED', 'PUBLIC',
                             '玻璃屋测试曲目', '', '<p>正文</p>', now(), now(), now()),
                            (99622, 99601, 'VIDEO', 'PUBLISHED', 'PUBLIC',
                             '试玩测试视频', '', '<p>正文</p>', now(), now(), now());

                        INSERT INTO content.music_article(article_id, album_title)
                        VALUES (99621, '玻璃屋测试专辑');

                        INSERT INTO content.video_article(article_id)
                        VALUES (99622);

                        INSERT INTO content.music_track(
                            id, article_id, title, artist, disc_number, track_number, position,
                            audio_asset_id, duration_ms
                        ) VALUES
                            (99631, 99621, 'House of Glass', '4EverfreeBrony', 1, 1, 0, 99611, NULL);

                        INSERT INTO content.video_episode(
                            id, article_id, title, position, video_asset_id, duration_ms
                        ) VALUES
                            (99641, 99622, 'P1 试玩', 0, 99612, NULL),
                            (99642, 99622, 'P2 已有手动时长', 1, 99612, 888000);
                        """);

                migrate(postgres, "151");

                List<String> assets = new ArrayList<>();
                try (var rows = sql.executeQuery("""
                        SELECT id, duration_ms, byte_size
                        FROM content.media_asset
                        WHERE id BETWEEN 99611 AND 99614
                        ORDER BY id
                        """)) {
                    while (rows.next()) {
                        assets.add(rows.getLong("id") + ":"
                                + rows.getObject("duration_ms") + ":"
                                + rows.getLong("byte_size"));
                    }
                }
                assertThat(assets).containsExactly(
                        "99611:271774:51314185",
                        "99612:901187:344264607",
                        "99613:999000:12345",
                        "99614:null:0"
                );

                try (var rows = sql.executeQuery("""
                        SELECT duration_ms FROM content.music_track WHERE id = 99631
                        """)) {
                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getLong("duration_ms")).isEqualTo(271774L);
                }

                List<String> episodes = new ArrayList<>();
                try (var rows = sql.executeQuery("""
                        SELECT id, duration_ms
                        FROM content.video_episode
                        WHERE id IN (99641, 99642)
                        ORDER BY id
                        """)) {
                    while (rows.next()) {
                        episodes.add(rows.getLong("id") + ":" + rows.getObject("duration_ms"));
                    }
                }
                assertThat(episodes).containsExactly(
                        "99641:901187",
                        "99642:888000"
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
