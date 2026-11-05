package com.eypasoft.euframe;

import com.eypasoft.euframe.testsupport.PostgresTestImage;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

import javax.sql.DataSource;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * V98：旧站头像修复。先迁到 V97 播种旧站形态的数据（资产挂 r2-legacy、指向桶里没有的对象），
 * 再迁 V98，核对「老站已换新头像的改指向、老站也取不到的置空」两类各做对，且不误伤别的字段。
 */
class LegacyAvatarRepairMigrationTest {
    private static final long WP_USER = 9_898_001L;      // 老站换过头像（LUMO_Xu）
    private static final long REPLACED_USER = 9_898_002L; // 老站换过头像（VesperXinHai）
    private static final long LOST_USER = 9_898_003L;     // 老站自己也取不到（downed）
    private static final long LOST_USER_TWO = 9_898_004L; // 老站自己也取不到（阳朵Sunflower）
    private static final long KEPT_USER = 9_898_005L;     // 头像正常，不该被动
    private static final long LEGACY_OWNER = 9_898_006L;  // 旧站导入时资产的归属人
    private static final long STALE_ASSET = 9_898_101L;
    private static final long REPLACED_ASSET = 9_898_102L;
    private static final long LOST_ASSET = 9_898_103L;
    private static final long LOST_ASSET_TWO = 9_898_104L;

    private static final String NEW_AVATAR = "uploads/2026/08/20260816035426102-彩彩摸鱼头_猫猫嘴版.jpg";
    private static final String NEW_AVATAR_TWO = "uploads/2026/08/20260827234656805-欣海头像（透明）.jpg";
    private static final String LOST_KEY = "uploads/2023/10/20231024080440397-thumbImage_1696694054188-150x150.jpg";
    private static final String LOST_KEY_TWO = "uploads/2026/06/20260603141950813-封面.jpg";

    @Test
    void repointsAvatarsTheOldSiteReplacedAndClearsTheOnesTheOldSiteLost() {
        try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            DataSource source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            Flyway.configure().dataSource(source).target("97").load().migrate();
            JdbcTemplate jdbc = new JdbcTemplate(source);
            seed(jdbc);

            Flyway.configure().dataSource(source).target("98").load().migrate();

            // 老站换过新头像的：指向新登记的对象，指向链接换掉
            Map<String, Object> wpUser = userRow(jdbc, WP_USER);
            long newAsset = jdbc.queryForObject(
                    "SELECT id FROM content.media_asset WHERE storage_location_code = 'r2-legacy' AND storage_key = ?",
                    Long.class, NEW_AVATAR);
            assertThat(wpUser).containsEntry("avatar", "/api/content/media-assets/" + newAsset + "/content");
            assertThat(jdbc.queryForMap("""
                    SELECT owner_id, media_kind, mime_type, byte_size, status, publicly_readable,
                           metadata ->> 'legacy' AS legacy, metadata ->> 'legacyMigrationStatus' AS migration_status
                    FROM content.media_asset WHERE id = ?""", newAsset))
                    .containsEntry("owner_id", WP_USER)
                    .containsEntry("media_kind", "IMAGE")
                    .containsEntry("mime_type", "image/jpeg")
                    .containsEntry("byte_size", 491_402L)
                    .containsEntry("status", "READY")
                    .containsEntry("publicly_readable", true)
                    .containsEntry("legacy", "true")
                    .containsEntry("migration_status", "VERIFIED_ON_GATEWAY_BUCKET");

            assertThat(userRow(jdbc, REPLACED_USER).get("avatar")).isEqualTo(
                    "/api/content/media-assets/"
                            + jdbc.queryForObject("SELECT id FROM content.media_asset WHERE storage_key = ?", Long.class, NEW_AVATAR_TWO)
                            + "/content");

            // 老站自己也取不到的：头像置空走默认样式，资产行本身保留
            assertThat(userRow(jdbc, LOST_USER)).containsEntry("avatar", null);
            assertThat(userRow(jdbc, LOST_USER_TWO)).containsEntry("avatar", null);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM content.media_asset WHERE id IN (?, ?)", Integer.class, LOST_ASSET, LOST_ASSET_TWO))
                    .isEqualTo(2);

            // 不误伤：别的用户与横幅字段不动，旧资产行也还在（别的引用还指着它）
            assertThat(userRow(jdbc, KEPT_USER)).containsEntry("avatar", "/api/content/media-assets/9898105/content");
            assertThat(userRow(jdbc, WP_USER)).containsEntry("banner", "https://cdn.eqmemory.cn/uploads/2024/02/old-banner.jpg");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM content.media_asset WHERE id IN (?, ?)", Integer.class, STALE_ASSET, REPLACED_ASSET))
                    .isEqualTo(2);
        }
    }

    private static Map<String, Object> userRow(JdbcTemplate jdbc, long id) {
        return jdbc.queryForMap("SELECT avatar, banner FROM identity.user_account WHERE id = ?", id);
    }

    private static void seed(JdbcTemplate jdbc) {
        // 老站里这几个用户名与 EUFrame 一致
        user(jdbc, WP_USER, "LUMO_Xu", legacyAssetLink(STALE_ASSET), "https://cdn.eqmemory.cn/uploads/2024/02/old-banner.jpg");
        user(jdbc, REPLACED_USER, "VesperXinHai", legacyAssetLink(REPLACED_ASSET), null);
        user(jdbc, LOST_USER, "downed", legacyAssetLink(LOST_ASSET), null);
        user(jdbc, LOST_USER_TWO, "阳朵Sunflower", legacyAssetLink(LOST_ASSET_TWO), null);
        user(jdbc, KEPT_USER, "kept-user", "/api/content/media-assets/9898105/content", null);
        user(jdbc, LEGACY_OWNER, "legacy-owner", null, null);

        legacyAsset(jdbc, STALE_ASSET, "uploads/2023/10/20231020195319987-0a07486367c6ce56af5eb35eb523a4bf0a6da5c7-150x150.jpg");
        legacyAsset(jdbc, REPLACED_ASSET, "uploads/2023/10/20231028180014214-Image_1697506377752-150x150.jpg");
        legacyAsset(jdbc, LOST_ASSET, LOST_KEY);
        legacyAsset(jdbc, LOST_ASSET_TWO, LOST_KEY_TWO);
        // 正常头像的资产行：不属于可修复名单，V98 不该动它
        legacyAsset(jdbc, 9_898_105L, "uploads/2024/06/20240601023541221-Screenshot_2024_0203_054912.png");
    }

    private static String legacyAssetLink(long assetId) {
        return "/api/content/media-assets/" + assetId + "/content";
    }

    private static void user(JdbcTemplate jdbc, long id, String username, String avatar, String banner) {
        jdbc.update("""
                INSERT INTO identity.user_account(id, username, avatar, banner, password, role, status, created_at, updated_at, version, token_version)
                VALUES (?, ?, ?, ?, 'x', 'USER', 1, now(), now(), 0, 0)
                """, id, username, avatar, banner);
    }

    private static void legacyAsset(JdbcTemplate jdbc, long id, String storageKey) {
        jdbc.update("""
                INSERT INTO content.media_asset (id, owner_id, storage_location_code, bucket_name, storage_key, media_kind,
                                                 mime_type, byte_size, sha256, status, publicly_readable)
                VALUES (?, ?, 'r2-legacy', 'eypabucket', ?, 'IMAGE', 'image/jpeg', 0, repeat('0', 64), 'READY', true)
                """, id, LEGACY_OWNER, storageKey);
    }
}
