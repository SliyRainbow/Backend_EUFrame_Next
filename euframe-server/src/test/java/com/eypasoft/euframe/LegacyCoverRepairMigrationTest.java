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
 * V99：旧站封面（hero 横幅）修复，与 V98 同源的另一半。先迁到 V97 播种旧站形态的数据，
 * 再迁 V99，核对「老站已换封面的改指向、老站也取不到的置空」两类各做对，且不误伤头像与别的用户。
 */
class LegacyCoverRepairMigrationTest {
    private static final long REPLACED_USER = 9_899_001L; // 老站换过封面（LUMO_Xu）
    private static final long LOST_USER = 9_899_002L;     // 老站自己也取不到（萤心糖糖）
    private static final long LOST_USER_TWO = 9_899_003L; // 老站自己也取不到（Sena）
    private static final long KEPT_USER = 9_899_004L;     // 封面正常，不该被动
    private static final long LEGACY_OWNER = 9_899_005L;
    private static final long STALE_ASSET = 9_899_101L;
    private static final long LOST_ASSET = 9_899_102L;
    private static final long LOST_ASSET_TWO = 9_899_103L;
    private static final long KEPT_ASSET = 9_899_104L;

    private static final String NEW_COVER = "uploads/2026/08/20260816042042708-1.jpg";
    private static final String LOST_KEY = "uploads/2023/10/20231021082212182-Image_1696552344472.jpg";
    private static final String LOST_KEY_TWO = "uploads/2024/04/20240427155828509-Cadence动图5.gif";

    @Test
    void repointsTheCoverTheOldSiteReplacedAndClearsTheOnesTheOldSiteLost() {
        try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            DataSource source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            Flyway.configure().dataSource(source).target("97").load().migrate();
            JdbcTemplate jdbc = new JdbcTemplate(source);
            seed(jdbc);

            Flyway.configure().dataSource(source).target("99").load().migrate();

            long newAsset = jdbc.queryForObject(
                    "SELECT id FROM content.media_asset WHERE storage_location_code = 'r2-legacy' AND storage_key = ?",
                    Long.class, NEW_COVER);
            assertThat(userRow(jdbc, REPLACED_USER)).containsEntry("banner", "/api/content/media-assets/" + newAsset + "/content");
            assertThat(jdbc.queryForMap("""
                    SELECT owner_id, media_kind, mime_type, byte_size, status, publicly_readable,
                           metadata ->> 'legacy' AS legacy
                    FROM content.media_asset WHERE id = ?""", newAsset))
                    .containsEntry("owner_id", REPLACED_USER)
                    .containsEntry("media_kind", "IMAGE")
                    .containsEntry("mime_type", "image/jpeg")
                    .containsEntry("byte_size", 299_440L)
                    .containsEntry("status", "READY")
                    .containsEntry("publicly_readable", true)
                    .containsEntry("legacy", "true");

            // 老站自己也取不到的：封面置空走默认底色，资产行保留
            assertThat(userRow(jdbc, LOST_USER)).containsEntry("banner", null);
            assertThat(userRow(jdbc, LOST_USER_TWO)).containsEntry("banner", null);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM content.media_asset WHERE id IN (?, ?)", Integer.class, LOST_ASSET, LOST_ASSET_TWO))
                    .isEqualTo(2);

            // 不误伤：头像字段没被碰、别的用户的封面不动、旧资产行还在
            assertThat(userRow(jdbc, REPLACED_USER)).containsEntry("avatar", "/api/content/media-assets/9899105/content");
            assertThat(userRow(jdbc, KEPT_USER)).containsEntry("banner", "/api/content/media-assets/" + KEPT_ASSET + "/content");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM content.media_asset WHERE id = ?", Integer.class, STALE_ASSET)).isEqualTo(1);
        }
    }

    private static Map<String, Object> userRow(JdbcTemplate jdbc, long id) {
        return jdbc.queryForMap("SELECT avatar, banner FROM identity.user_account WHERE id = ?", id);
    }

    private static void seed(JdbcTemplate jdbc) {
        user(jdbc, LEGACY_OWNER, "legacy-owner", null, null);
        // 老站换过封面：封面指着桶里没有的旧对象，头像正常（V99 不该动它）
        user(jdbc, REPLACED_USER, "LUMO_Xu", "/api/content/media-assets/9899105/content",
                "/api/content/media-assets/9899101/content");
        user(jdbc, LOST_USER, "萤心糖糖", null, "/api/content/media-assets/9899102/content");
        user(jdbc, LOST_USER_TWO, "Sena", null, "/api/content/media-assets/9899103/content");
        user(jdbc, KEPT_USER, "kept-user", null, "/api/content/media-assets/9899104/content");

        legacyAsset(jdbc, STALE_ASSET, "uploads/2024/02/20240229042908330-合成-1_00007.jpg");
        legacyAsset(jdbc, LOST_ASSET, LOST_KEY);
        legacyAsset(jdbc, LOST_ASSET_TWO, LOST_KEY_TWO);
        legacyAsset(jdbc, KEPT_ASSET, "uploads/2024/06/20240601023541221-Screenshot_2024_0203_054912.png");
        legacyAsset(jdbc, 9_899_105L, "uploads/2026/08/20260816035426102-彩彩摸鱼头_猫猫嘴版.jpg");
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
