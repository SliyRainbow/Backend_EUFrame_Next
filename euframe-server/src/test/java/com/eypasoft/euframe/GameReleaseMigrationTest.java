package com.eypasoft.euframe;

import com.eypasoft.euframe.testsupport.PostgresTestImage;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * V79 把老的平铺资源包按 version_name 分组挂到版本下：先迁到 V78 播种老结构的包，再继续迁移。
 */
class GameReleaseMigrationTest {
    private static final long AUTHOR = 9_874_001L;
    private static final long GAME = 9_874_101L;
    private static final long OTHER_GAME = 9_874_102L;

    @Test
    void groupsPackagesIntoReleasesByVersionNameKeepingIdsAndOrder() {
        try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            var source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            Flyway.configure().dataSource(source).target("78").load().migrate();
            var jdbc = new JdbcTemplate(source);
            jdbc.update("""
                    INSERT INTO identity.user_account(id, username, password, role, status, created_at, updated_at, version, token_version)
                    VALUES (?, 'v79-author', 'x', 'USER', 1, now(), now(), 0, 0)
                    """, AUTHOR);
            game(jdbc, GAME);
            game(jdbc, OTHER_GAME);
            // 老结构：按作品平铺，版本号可空、大小写与空白不一；(platform, architecture, version_name) 在空版本号时不唯一
            pkg(jdbc, 1, GAME, "WINDOWS", null, 0);
            pkg(jdbc, 2, GAME, "LINUX", " v1 ", 1);
            pkg(jdbc, 3, GAME, "WINDOWS", null, 2);
            pkg(jdbc, 4, GAME, "ANDROID", "V1", 3);
            pkg(jdbc, 5, GAME, "WINDOWS", "2.0", 4);
            pkg(jdbc, 6, OTHER_GAME, "OTHER", null, 7);

            Flyway.configure().dataSource(source).target("79").load().migrate();

            List<Map<String, Object>> releases = jdbc.queryForList(
                    "SELECT id, version_name, position FROM content.game_release WHERE article_id = ? ORDER BY position", GAME);
            assertThat(releases).extracting(row -> row.get("version_name") == null ? null : ((String) row.get("version_name")).toLowerCase())
                    .containsExactly(null, "v1", "2.0");
            assertThat(releases).extracting(row -> row.get("position")).containsExactly(0, 1, 2);

            assertThat(packagesOf(jdbc, (Long) releases.get(0).get("id"))).containsExactly(packageId(1), packageId(3));
            assertThat(packagesOf(jdbc, (Long) releases.get(1).get("id"))).containsExactly(packageId(2), packageId(4));
            assertThat(packagesOf(jdbc, (Long) releases.get(2).get("id"))).containsExactly(packageId(5));
            assertThat(jdbc.queryForList(
                    "SELECT position FROM content.game_package WHERE release_id = ? ORDER BY position", Integer.class,
                    releases.get(0).get("id"))).containsExactly(0, 1);
            assertThat(jdbc.queryForObject(
                    "SELECT count(*) FROM content.game_release WHERE article_id = ?", Long.class, OTHER_GAME)).isEqualTo(1);
            assertThat(jdbc.queryForObject(
                    "SELECT count(*) FROM content.article_media WHERE role = 'GAME_PACKAGE'", Long.class)).isEqualTo(6);

            long releaseId = (Long) releases.get(2).get("id");
            long unusedAsset = asset(jdbc, 7);
            assertThatThrownBy(() -> jdbc.update("""
                    INSERT INTO content.game_package (article_id, release_id, asset_id, platform, architecture, position)
                    VALUES (?, ?, ?, 'WINDOWS', 'MIPS', 1)
                    """, GAME, releaseId, unusedAsset)).isInstanceOf(DataIntegrityViolationException.class);
            jdbc.update("""
                    INSERT INTO content.game_package (article_id, release_id, asset_id, platform, architecture, position)
                    VALUES (?, ?, ?, 'WINDOWS', 'X64', 1)
                    """, GAME, releaseId, unusedAsset);
            assertThatThrownBy(() -> jdbc.update("""
                    INSERT INTO content.game_download_link (article_id, release_id, label, url, position)
                    VALUES (?, ?, '网盘', 'http://pan.baidu.com/s/1', 0)
                    """, GAME, releaseId)).isInstanceOf(DataIntegrityViolationException.class);
            // 链接所属作品必须与版本一致
            assertThatThrownBy(() -> jdbc.update("""
                    INSERT INTO content.game_download_link (article_id, release_id, label, url, position)
                    VALUES (?, ?, '网盘', 'https://pan.baidu.com/s/1', 0)
                    """, OTHER_GAME, releaseId)).isInstanceOf(DataIntegrityViolationException.class);
            assertThatThrownBy(() -> jdbc.update(
                    "INSERT INTO content.game_release (article_id, version_name, position) VALUES (?, '2.0', 9)", GAME))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
    }

    /** 播种的包用高位 id，与表的自增序列错开 */
    private static long packageId(long index) {
        return 9_874_300L + index;
    }

    private static List<Long> packagesOf(JdbcTemplate jdbc, long releaseId) {
        return jdbc.queryForList("SELECT id FROM content.game_package WHERE release_id = ? ORDER BY position", Long.class, releaseId);
    }

    private static void game(JdbcTemplate jdbc, long id) {
        jdbc.update("""
                INSERT INTO content.article (id, author_id, article_type, status, visibility, title, body_html, published_at)
                VALUES (?, ?, 'GAME', 'PUBLISHED', 'PUBLIC', '老游戏', '', now())
                """, id, AUTHOR);
        jdbc.update("INSERT INTO content.game_article (article_id) VALUES (?)", id);
    }

    private static long asset(JdbcTemplate jdbc, long index) {
        long assetId = 9_874_200L + index;
        jdbc.update("""
                INSERT INTO content.media_asset (id, owner_id, storage_provider, bucket_name, storage_key, media_kind, mime_type,
                                                 byte_size, sha256, status)
                VALUES (?, ?, 'LEGACY_REMOTE', '', ?, 'OTHER', 'application/zip', 0, repeat('0', 64), 'READY')
                """, assetId, AUTHOR, "https://cdn.eqmemory.cn/uploads/game-" + index + ".zip");
        return assetId;
    }

    private static void pkg(JdbcTemplate jdbc, long id, long gameId, String platform, String versionName, int position) {
        long assetId = asset(jdbc, id);
        jdbc.update("""
                INSERT INTO content.game_package (id, article_id, asset_id, platform, architecture, version_name, position)
                VALUES (?, ?, ?, ?, 'ANY', ?, ?)
                """, packageId(id), gameId, assetId, platform, versionName, position);
    }
}
