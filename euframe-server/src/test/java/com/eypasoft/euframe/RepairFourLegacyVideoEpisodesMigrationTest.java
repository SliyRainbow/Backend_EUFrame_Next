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
 * 验证 V152 迁移在保持原作者媒体资产归属（owner_id = article.author_id）的前提下，
 * 准确修复 4 篇存量已发布视频作品的失效剧集、同步最新熟肉片源与字幕、回填补传文件元数据，并将已解除引用的 404 旧资产标记为 DELETED。
 */
class RepairFourLegacyVideoEpisodesMigrationTest {

    @Test
    void repairsFourLegacyVideoArticlesPreservingAuthorOwnershipAndSubtitles() throws Exception {
        try (var postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            migrate(postgres, "151");
            try (var connection = DriverManager.getConnection(
                    postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                 var sql = connection.createStatement()) {
                sql.execute("""
                        INSERT INTO identity.user_account(id, username, password, role, status, created_at, updated_at)
                        VALUES
                            (191, 'IceApple', 'unused', 'USER', 1, now(), now()),
                            (202, 'Fish Food', 'unused', 'USER', 1, now(), now()),
                            (2165, 'UNIGITA', 'unused', 'USER', 1, now(), now());

                        INSERT INTO content.article(
                            id, author_id, article_type, status, visibility, title, summary, body_html,
                            published_at, created_at, updated_at
                        ) VALUES
                            (234, 202, 'VIDEO', 'PUBLISHED', 'PUBLIC',
                             '基督山黛西-壹（A STORY TOLD ）', '', '<p>正文</p>', now(), now(), now()),
                            (270, 191, 'VIDEO', 'PUBLISHED', 'PUBLIC',
                             '【PMV】 天琴的人类学动画版（anthropology）', '', '<p>正文</p>', now(), now(), now()),
                            (643, 202, 'VIDEO', 'PUBLISHED', 'PUBLIC',
                             '【纪录片】最后一次Bronycon：对马圈的一次重新审视', '', '<p>正文</p>', now(), now(), now()),
                            (685, 2165, 'VIDEO', 'PUBLISHED', 'PUBLIC',
                             '【原创PMV】蹦蹦跳跳小马驹 （Jumping Pony）', '', '<p>正文</p>', now(), now(), now());

                        INSERT INTO content.video_article(article_id)
                        VALUES (234), (270), (643), (685);

                        INSERT INTO content.media_asset(
                            id, owner_id, storage_location_code, bucket_name, storage_key, original_filename,
                            media_kind, mime_type, byte_size, duration_ms, status
                        ) VALUES
                            (1710, 202, 'r2-primary', 'wordpress',
                             'uploads/2023/10/20231029112307479-_-The-Count-of-Monte-Cristo-musical1.h265.mp4',
                             'musical1.h265.mp4', 'VIDEO', 'video/mp4', 0, NULL, 'READY'),
                            (1759, 202, 'r2-primary', 'wordpress',
                             'uploads/2023/10/20231030161955740-20231029205803344-_-The-Count-of-Monte-Cristo-musical1.h264.mp4',
                             'musical1.h264.mp4', 'VIDEO', 'video/mp4', 12303865, 173152, 'READY'),
                            (3290, 202, 'r2-primary', 'wordpress',
                             'uploads/2024/02/20240222171743138-基督山黛西1生肉.mp4',
                             '基督山黛西1生肉.mp4', 'VIDEO', 'video/mp4', 7557917, 173152, 'READY'),
                            (1988, 191, 'r2-primary', 'wordpress',
                             'uploads/2023/11/20231117232140194-Anthropology天琴的人类学-1.mp4',
                             'Anthropology-1.mp4', 'VIDEO', 'video/mp4', 0, NULL, 'READY'),
                            (3238, 191, 'r2-primary', 'wordpress',
                             'uploads/2024/02/20240216193025204-Anthropology-Lyra-s-Song-WIP-Rough-Storyboard.mp4',
                             'Storyboard.mp4', 'VIDEO', 'video/mp4', 4166453, 140132, 'READY'),
                            (3960, 202, 'r2-primary', 'wordpress',
                             'uploads/2024/07/20240710124655442-The-Last-Bronycon：-a-fandom-autopsy-4fVOF2PiHnc.mp4',
                             'Bronycon-v0.mp4', 'VIDEO', 'video/mp4', 0, NULL, 'READY'),
                            (4233, 202, 'r2-primary', 'wordpress',
                             'uploads/2024/09/20240901144529116-【最终版】The-Last-Bronycon：-a-fandom-autopsy-4fVOF2PiHnc.mp4',
                             'Bronycon-final.mp4', 'VIDEO', 'video/mp4', 1466573916, 4286520, 'READY'),
                            (3985, 202, 'r2-primary', 'wordpress',
                             'uploads/2024/07/20240711234904886-The-Last-Bronycon：-a-fandom-autopsy-4fVOF2PiHnc.mp4',
                             'Bronycon-raw.mp4', 'VIDEO', 'video/mp4', 1932759103, 4286520, 'READY'),
                            (4180, 202, 'r2-primary', 'wordpress',
                             'uploads/2024/08/20240815212251795-【双语字幕】The-Last-Bronycon：-a-fandom-autopsy.ass',
                             'Bronycon-old.ass', 'SUBTITLE', 'text/plain', 0, NULL, 'READY'),
                            (4232, 202, 'r2-primary', 'wordpress',
                             'uploads/2024/09/20240901142619638-【最终版】The-Last-Bronycon：-a-fandom-autopsy-4fVOF2PiHnc.ass',
                             'Bronycon-final.ass', 'SUBTITLE', 'text/plain', 0, NULL, 'READY'),
                            (4449, 2165, 'r2-primary', 'wordpress',
                             'uploads/2024/12/20241208110907585-Jumping-Pony-PMV-EQM.mov',
                             'Jumping-Pony-PMV-EQM.mov', 'VIDEO', 'video/mp4', 0, NULL, 'READY');

                        INSERT INTO content.video_episode(id, article_id, title, position, video_asset_id, duration_ms)
                        VALUES
                            (209, 234, '基督山黛西-壹（A STORY TOLD ） 1', 0, 1710, NULL),
                            (210, 234, '基督山黛西-壹（A STORY TOLD ） 2', 1, 1759, 173152),
                            (211, 234, '基督山黛西-壹（A STORY TOLD ） 3', 2, 3290, 173152),
                            (245, 270, '【PMV】 天琴的人类学动画版（anthropology） 1', 0, 1988, NULL),
                            (246, 270, '【PMV】 天琴的人类学动画版（anthropology） 2', 1, 3238, 140132),
                            (640, 643, '【纪录片】最后一次Bronycon：对马圈的一次重新审视 1', 0, 3960, NULL),
                            (641, 643, '【纪录片】最后一次Bronycon：对马圈的一次重新审视 2', 1, 4233, 4286520),
                            (642, 643, '生肉资源', 2, 3985, 4286520),
                            (711, 685, '【原创PMV】蹦蹦跳跳小马驹 （Jumping Pony）', 0, 4449, NULL);

                        INSERT INTO content.video_subtitle(
                            id, episode_id, asset_id, language_tag, label, subtitle_format, is_default, position
                        ) VALUES
                            (28, 640, 4180, 'zh-CN', 'Chinese', 'ASS', false, 0),
                            (29, 642, 4232, 'zh-CN', 'Chinese', 'ASS', false, 0);

                        INSERT INTO content.article_download(id, article_id, asset_id, policy, position)
                        VALUES
                            (502, 234, 1710, 'ALLOW', 0),
                            (504, 234, 1759, 'ALLOW', 1),
                            (505, 234, 3290, 'ALLOW', 2),
                            (665, 270, 1988, 'ALLOW', 0),
                            (667, 270, 3238, 'ALLOW', 1),
                            (1814, 643, 3960, 'ALLOW', 0),
                            (1815, 643, 4180, 'ALLOW', 1),
                            (1816, 643, 4232, 'ALLOW', 2),
                            (1818, 643, 4233, 'ALLOW', 3),
                            (1819, 643, 3985, 'ALLOW', 4),
                            (1934, 685, 4449, 'ALLOW', 0);

                        INSERT INTO content.article_asset(id, article_id, asset_id, asset_role, position)
                        VALUES
                            (299, 234, 1710, 'SOURCE', 0),
                            (300, 234, 1759, 'SOURCE', 1),
                            (301, 234, 3290, 'SOURCE', 2),
                            (451, 270, 1988, 'SOURCE', 0),
                            (452, 270, 3238, 'SOURCE', 1),
                            (1413, 643, 4180, 'DOWNLOAD', 0),
                            (1414, 643, 4232, 'DOWNLOAD', 1),
                            (1415, 643, 3960, 'SOURCE', 0),
                            (1416, 643, 4233, 'SOURCE', 1),
                            (1417, 643, 3985, 'SOURCE', 2),
                            (1519, 685, 4449, 'SOURCE', 0);
                        """);

                migrate(postgres, "152");

                List<String> episodes = new ArrayList<>();
                try (var rows = sql.executeQuery("""
                        SELECT ve.article_id, ve.position, ve.title, ve.duration_ms, ma.owner_id, ma.byte_size
                        FROM content.video_episode ve
                        JOIN content.media_asset ma ON ma.id = ve.video_asset_id
                        ORDER BY ve.article_id, ve.position
                        """)) {
                    while (rows.next()) {
                        episodes.add(rows.getLong("article_id") + ":"
                                + rows.getInt("position") + ":"
                                + rows.getString("title") + ":"
                                + rows.getLong("duration_ms") + ":"
                                + rows.getLong("owner_id") + ":"
                                + rows.getLong("byte_size"));
                    }
                }
                assertThat(episodes).containsExactly(
                        "234:0:熟肉版:173152:202:12303865",
                        "234:1:生肉版:173152:202:7557917",
                        "270:0:熟肉正片:158151:191:9622417",
                        "270:1:分镜花絮（WIP Rough Storyboard）:140132:191:4166453",
                        "643:0:熟肉版:4286520:202:1466573916",
                        "643:1:生肉资源:4286520:202:1932759103",
                        "685:0:【原创PMV】蹦蹦跳跳小马驹 （Jumping Pony）:50048:2165:7899859"
                );

                List<String> assetStatuses = new ArrayList<>();
                try (var rows = sql.executeQuery("""
                        SELECT id, status, byte_size
                        FROM content.media_asset
                        WHERE id IN (1710, 1988, 3960, 4180, 4232, 4449)
                        ORDER BY id
                        """)) {
                    while (rows.next()) {
                        assetStatuses.add(rows.getLong("id") + ":"
                                + rows.getString("status") + ":"
                                + rows.getLong("byte_size"));
                    }
                }
                assertThat(assetStatuses).containsExactly(
                        "1710:DELETED:0",
                        "1988:DELETED:0",
                        "3960:DELETED:0",
                        "4180:READY:326187",
                        "4232:READY:316810",
                        "4449:READY:7899859"
                );

                try (var rows = sql.executeQuery("""
                        SELECT count(*), bool_and(is_default)
                        FROM content.video_subtitle vs
                        JOIN content.video_episode ve ON ve.id = vs.episode_id
                        WHERE ve.article_id = 643
                        """)) {
                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getInt(1)).isEqualTo(1);
                    assertThat(rows.getBoolean(2)).isTrue();
                }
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
