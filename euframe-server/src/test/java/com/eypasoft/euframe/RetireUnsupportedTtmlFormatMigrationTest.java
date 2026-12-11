package com.eypasoft.euframe;

import com.eypasoft.euframe.testsupport.PostgresTestImage;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;

import java.sql.DriverManager;
import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 验证 V147 迁移剔除历史 {@code upload_policy} 中的 {@code ttml} 扩展名并收紧歌词/字幕表的格式约束。
 */
class RetireUnsupportedTtmlFormatMigrationTest {

    @Test
    void stripsTtmlFromUploadPolicyAndTightensSubtitleAndLyricsFormatConstraints() throws Exception {
        try (var postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            migrate(postgres, "146");
            try (var connection = DriverManager.getConnection(
                    postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                 var sql = connection.createStatement()) {
                sql.execute("""
                        INSERT INTO system.configuration(config_key, config_name, config_value, description)
                        VALUES (
                            'upload_policy',
                            '上传策略',
                            '{"extensionMode":"ALLOWLIST","extensions":["png","vtt",".TTML","lrc"],"subtitleMaxSizeMb":10}',
                            'test'
                        )
                        ON CONFLICT (config_key) DO UPDATE SET config_value = EXCLUDED.config_value;

                        INSERT INTO identity.user_account(id, username, password, role, status, created_at, updated_at)
                        VALUES (99201, 'ttml-author', 'unused', 'USER', 1, now(), now());

                        INSERT INTO content.media_asset(
                            id, owner_id, storage_location_code, storage_key,
                            media_kind, mime_type, byte_size, sha256, status
                        ) VALUES
                            (99201, 99201, 'local', 'audio/99201.mp3', 'AUDIO', 'audio/mpeg', 64, repeat('a', 64), 'READY'),
                            (99202, 99201, 'local', 'video/99202.mp4', 'VIDEO', 'video/mp4', 64, repeat('b', 64), 'READY'),
                            (99203, 99201, 'local', 'sub/99203.vtt', 'SUBTITLE', 'text/vtt', 32, repeat('c', 64), 'READY');

                        INSERT INTO content.article(
                            id, author_id, article_type, status, visibility, title, summary, body_html, created_at, updated_at
                        ) VALUES
                            (99201, 99201, 'MUSIC', 'DRAFT', 'PRIVATE', '测试专辑', '', '', now(), now()),
                            (99202, 99201, 'VIDEO', 'DRAFT', 'PRIVATE', '测试视频', '', '', now(), now());

                        INSERT INTO content.music_article(article_id, album_title, album_artist)
                        VALUES (99201, 'Album', 'Artist');
                        INSERT INTO content.video_article(article_id)
                        VALUES (99202);
                        INSERT INTO content.music_track(id, article_id, disc_number, track_number, position, title, audio_asset_id)
                        VALUES (99201, 99201, 1, 1, 0, 'Track 1', 99201);
                        INSERT INTO content.music_lyrics(id, track_id, language_tag, lyrics_format, content_text, is_default)
                        VALUES
                            (99201, 99201, 'en', 'TTML', '<tt/>', false),
                            (99202, 99201, 'zh-CN', 'LRC', '[00:00.00]歌词', true);

                        INSERT INTO content.video_episode(id, article_id, position, title, video_asset_id)
                        VALUES (99201, 99202, 0, 'Episode 1', 99202);
                        INSERT INTO content.video_subtitle(id, episode_id, asset_id, language_tag, subtitle_format, is_default, position)
                        VALUES
                            (99201, 99201, 99203, 'en', 'TTML', false, 0),
                            (99202, 99201, 99203, 'zh-CN', 'VTT', true, 1);
                        """);

                migrate(postgres, "147");

                try (var rows = sql.executeQuery(
                        "SELECT config_value::jsonb -> 'extensions' AS exts FROM system.configuration WHERE config_key = 'upload_policy'")) {
                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getString("exts")).isEqualTo("[\"png\", \"vtt\", \"lrc\"]");
                }

                try (var rows = sql.executeQuery("SELECT lyrics_format FROM content.music_lyrics WHERE track_id = 99201")) {
                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getString("lyrics_format")).isEqualTo("LRC");
                    assertThat(rows.next()).isFalse();
                }

                try (var rows = sql.executeQuery("SELECT subtitle_format FROM content.video_subtitle WHERE episode_id = 99201")) {
                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getString("subtitle_format")).isEqualTo("VTT");
                    assertThat(rows.next()).isFalse();
                }

                assertThatThrownBy(() -> sql.execute("""
                        INSERT INTO content.music_lyrics(track_id, language_tag, lyrics_format, content_text)
                        VALUES (99201, 'ja', 'TTML', '<tt/>')
                        """))
                        .isInstanceOf(SQLException.class)
                        .hasMessageContaining("ck_music_lyrics_format");

                assertThatThrownBy(() -> sql.execute("""
                        INSERT INTO content.video_subtitle(episode_id, asset_id, language_tag, subtitle_format, position)
                        VALUES (99201, 99203, 'ja', 'TTML', 2)
                        """))
                        .isInstanceOf(SQLException.class)
                        .hasMessageContaining("ck_video_subtitle_format");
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
