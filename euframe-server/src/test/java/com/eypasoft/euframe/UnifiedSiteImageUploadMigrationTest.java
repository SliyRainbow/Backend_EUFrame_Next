package com.eypasoft.euframe;

import com.eypasoft.euframe.testsupport.PostgresTestImage;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

import javax.sql.DataSource;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * V96：站内小图并入统一上传管线。先迁到 V95 播种老上传口（/api/uploads/）写下的各种引用，再迁 V96 核对。
 */
class UnifiedSiteImageUploadMigrationTest {
    private static final long MEMBER = 9_896_001L;
    private static final long AUTHOR = 9_896_002L;
    private static final long ADMIN = 9_896_003L;
    private static final long STRANGER = 9_896_004L;
    private static final long ARTICLE = 9_896_101L;
    private static final long TOPIC = 9_896_201L;
    private static final String UPLOADS = "/api/uploads/2026/09/01/";

    @Test
    void registersTheOldUploadsAsAssetsAndRewritesEveryReference() {
        try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            DataSource source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            Flyway.configure().dataSource(source).target("95").load().migrate();
            JdbcTemplate jdbc = new JdbcTemplate(source);
            seed(jdbc);

            Flyway.configure().dataSource(source).target("96").load().migrate();

            // 文件留在原来的上传目录：登记到本地存储位置 legacy-uploads
            Map<String, Object> location = jdbc.queryForMap("""
                    SELECT provider_kind, delivery_mode, default_upload, settings_json
                    FROM system.storage_location WHERE location_code = 'legacy-uploads'""");
            assertThat(location).containsEntry("provider_kind", "local").containsEntry("delivery_mode", "application-stream")
                    .containsEntry("default_upload", false).containsEntry("settings_json", "{\"root\":\"./uploads\"}");

            long avatar = assetIdByKey(jdbc, "2026/09/01/a.png");
            assertThat(jdbc.queryForMap("SELECT avatar, banner FROM identity.user_account WHERE id = ?", MEMBER))
                    .containsEntry("avatar", site(avatar)).containsEntry("banner", "https://cdn.example.com/b.png");
            assertThat(jdbc.queryForMap("""
                    SELECT owner_id, media_kind, mime_type, publicly_readable, original_filename
                    FROM content.media_asset WHERE id = ?""", avatar))
                    .containsEntry("owner_id", MEMBER).containsEntry("media_kind", "IMAGE").containsEntry("mime_type", "image/png")
                    .containsEntry("publicly_readable", true).containsEntry("original_filename", "a.png");

            // 帖子：封面、预览图、正文里的同一张图是同一个资产；纯文字里提到的地址不动
            long cover = assetIdByKey(jdbc, "2026/09/01/cover.png");
            assertThat(jdbc.queryForMap("""
                    SELECT cover_image, content_html, array_to_string(preview_images, ',') AS previews
                    FROM forum.topic WHERE id = ?""", TOPIC))
                    .containsEntry("cover_image", site(cover))
                    .containsEntry("previews", site(cover) + ",https://example.org/kept.png")
                    .containsEntry("content_html", "<p><img src=\"" + site(cover) + "\"></p><p>原地址 " + UPLOADS + "text.png</p>");
            long reply = assetIdByKey(jdbc, "2026/09/01/reply.png");
            assertThat(jdbc.queryForObject("SELECT content_html FROM forum.reply WHERE topic_id = ?", String.class, TOPIC))
                    .isEqualTo("<p><img src='" + site(reply) + "'></p>");
            assertThat(owner(jdbc, reply)).isEqualTo(AUTHOR);

            long comment = assetIdByKey(jdbc, "2026/09/01/comment.png");
            assertThat(jdbc.queryForObject("SELECT content_html FROM interaction.comment WHERE article_id = ?", String.class, ARTICLE))
                    .isEqualTo("<p><img src=\"" + site(comment) + "\"></p>");

            long shop = assetIdByKey(jdbc, "2026/09/01/shop.png");
            assertThat(jdbc.queryForObject("SELECT logo_url FROM commerce.merchant WHERE owner_user_id = ?", String.class, AUTHOR))
                    .isEqualTo(site(shop));
            assertThat(owner(jdbc, shop)).isEqualTo(AUTHOR);

            // 装扮目录表里没记上传人：记在管理员名下，公开
            long frame = assetIdByKey(jdbc, "2026/09/01/frame.png");
            assertThat(jdbc.queryForObject("SELECT image_url FROM decoration.catalog_item WHERE name = '旧头像框'", String.class))
                    .isEqualTo(site(frame));
            assertThat(owner(jdbc, frame)).isEqualTo(ADMIN);

            // 主题只给本人看：用到的图不是公开素材
            long background = assetIdByKey(jdbc, "2026/09/01/bg.jpg");
            assertThat(jdbc.queryForObject("SELECT settings->'background'->'image'->>'url' FROM theme.user_theme WHERE user_id = ?",
                    String.class, MEMBER)).isEqualTo(site(background));
            assertThat(jdbc.queryForMap("SELECT owner_id, publicly_readable, mime_type FROM content.media_asset WHERE id = ?", background))
                    .containsEntry("owner_id", MEMBER).containsEntry("publicly_readable", false).containsEntry("mime_type", "image/jpeg");

            // 原来的上传口给不出的地址（跳目录）原样留着，本来就打不开
            assertThat(jdbc.queryForObject("SELECT avatar FROM identity.user_account WHERE id = ?", String.class, STRANGER))
                    .isEqualTo("/api/uploads/../../etc/passwd");

            // 上传会话有了用途，老会话都是作品素材
            assertThat(jdbc.queryForObject("""
                    SELECT column_default FROM information_schema.columns
                    WHERE table_schema = 'content' AND table_name = 'media_upload_session' AND column_name = 'purpose'""", String.class))
                    .contains("WORK");

            // 地址 CHECK 不再认 /api/uploads/
            assertThatThrownBy(() -> jdbc.update("""
                    INSERT INTO decoration.catalog_item (kind, name, image_url, price_points)
                    VALUES ('AVATAR_FRAME', '新头像框', '/api/uploads/2026/10/01/x.png', 100)"""))
                    .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_catalog_item_image_url");
        }
    }

    @Test
    void createsNoStorageLocationWhenNothingUsedTheOldUploads() {
        try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            DataSource source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            Flyway.configure().dataSource(source).target("96").load().migrate();

            assertThat(new JdbcTemplate(source).queryForObject(
                    "SELECT count(*) FROM system.storage_location WHERE location_code = 'legacy-uploads'", Long.class)).isZero();
        }
    }

    private static void seed(JdbcTemplate jdbc) {
        user(jdbc, MEMBER, "USER", UPLOADS + "a.png", "https://cdn.example.com/b.png");
        user(jdbc, AUTHOR, "USER", null, null);
        user(jdbc, ADMIN, "ADMIN", null, null);
        user(jdbc, STRANGER, "USER", "/api/uploads/../../etc/passwd", null);

        jdbc.update("INSERT INTO forum.board (id, slug, name) VALUES (9896001, 'v96-board', '版块')");
        jdbc.update("""
                INSERT INTO forum.topic (id, board_id, author_id, title, content_html, cover_image, preview_images, published_at)
                VALUES (?, 9896001, ?, '帖子', ?, ?, ARRAY[?, 'https://example.org/kept.png'], now())""",
                TOPIC, MEMBER, "<p><img src=\"" + UPLOADS + "cover.png\"></p><p>原地址 " + UPLOADS + "text.png</p>",
                UPLOADS + "cover.png", UPLOADS + "cover.png");
        jdbc.update("INSERT INTO forum.reply (id, topic_id, author_id, content_html, floor_no) VALUES (9896251, ?, ?, ?, 1)",
                TOPIC, AUTHOR, "<p><img src='" + UPLOADS + "reply.png'></p>");

        jdbc.update("""
                INSERT INTO content.article (id, author_id, article_type, status, visibility, content_rating, title, body_html, published_at)
                VALUES (?, ?, 'GALLERY', 'PUBLISHED', 'PUBLIC', 'GENERAL', '作品', '', now())""", ARTICLE, AUTHOR);
        jdbc.update("INSERT INTO interaction.comment (id, article_id, user_id, content_text, content_html) VALUES (9896301, ?, ?, '配图', ?)",
                ARTICLE, MEMBER, "<p><img src=\"" + UPLOADS + "comment.png\"></p>");

        jdbc.update("INSERT INTO commerce.merchant (id, owner_user_id, display_name, logo_url) VALUES (9896401, ?, '小铺', ?)",
                AUTHOR, UPLOADS + "shop.png");
        jdbc.update("INSERT INTO decoration.catalog_item (kind, name, image_url, price_points) VALUES ('AVATAR_FRAME', '旧头像框', ?, 100)",
                UPLOADS + "frame.png");
        jdbc.update("INSERT INTO theme.user_theme (user_id, schema_version, settings) VALUES (?, 1, CAST(? AS jsonb))",
                MEMBER, "{\"background\": {\"image\": {\"url\": \"" + UPLOADS + "bg.jpg\"}}}");
    }

    private static void user(JdbcTemplate jdbc, long id, String role, String avatar, String banner) {
        jdbc.update("""
                INSERT INTO identity.user_account(id, username, password, role, status, avatar, banner, created_at, updated_at, version, token_version)
                VALUES (?, ?, 'x', ?, 1, ?, ?, now(), now(), 0, 0)
                """, id, "v96-" + id, role, avatar, banner);
    }

    private static long assetIdByKey(JdbcTemplate jdbc, String key) {
        List<Long> ids = jdbc.queryForList(
                "SELECT id FROM content.media_asset WHERE storage_provider = 'legacy-uploads' AND storage_key = ?", Long.class, key);
        assertThat(ids).as("asset for %s", key).hasSize(1);
        return ids.getFirst();
    }

    private static long owner(JdbcTemplate jdbc, long assetId) {
        return jdbc.queryForObject("SELECT owner_id FROM content.media_asset WHERE id = ?", Long.class, assetId);
    }

    private static String site(long assetId) {
        return "/api/content/media-assets/" + assetId + "/content";
    }
}
