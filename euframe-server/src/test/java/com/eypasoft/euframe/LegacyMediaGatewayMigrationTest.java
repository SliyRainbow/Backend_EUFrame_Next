package com.eypasoft.euframe;

import com.eypasoft.euframe.testsupport.PostgresTestImage;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

import javax.sql.DataSource;
import java.sql.Timestamp;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * V95：旧站上传改由 EUFrame 的媒体网关交付。先迁到 V94 播种旧站形态的数据，再迁 V95 核对每一处改写。
 */
class LegacyMediaGatewayMigrationTest {
    private static final long AUTHOR = 9_895_001L;
    private static final long MEMBER = 9_895_002L;
    private static final long ARTICLE = 9_895_101L;
    private static final long NOVEL = 9_895_102L;
    private static final long RESTRICTED = 9_895_103L;
    private static final long BORROWING = 9_895_104L;
    private static final long CHAPTER = 9_895_151L;
    private static final long TOPIC = 9_895_201L;
    private static final long WORDPRESS_COPY = 9_895_301L;
    private static final long ATTACHED_COPY = 9_895_302L;
    private static final long ENCODED = 9_895_303L;
    private static final long OUTSIDE = 9_895_304L;
    private static final long RESTRICTED_COVER = 9_895_305L;
    private static final long BANNER = 9_895_306L;
    private static final long MEMBERS_UPLOAD = 9_895_307L;
    private static final String CDN = "https://cdn.eqmemory.cn/uploads/2023/10/";
    private static final Timestamp EDITED = Timestamp.valueOf("2024-05-01 08:00:00");

    @Test
    void movesTheOldSiteUploadsBehindTheGatewayAndRewritesEveryReference() {
        try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            DataSource source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            Flyway.configure().dataSource(source).target("94").load().migrate();
            JdbcTemplate jdbc = new JdbcTemplate(source);
            seed(jdbc);

            Flyway.configure().dataSource(source).target("95").load().migrate();

            Map<String, Object> location = jdbc.queryForMap("""
                    SELECT provider_kind, delivery_mode, delivery_base_url, default_upload, settings_json, encrypted_secrets
                    FROM system.storage_location WHERE location_code = 'r2-legacy'""");
            assertThat(location).containsEntry("provider_kind", "r2-binding").containsEntry("delivery_mode", "worker-gateway")
                    .containsEntry("delivery_base_url", "https://file.eqmemory.cn").containsEntry("default_upload", false)
                    .containsEntry("encrypted_secrets", "");
            assertThat((String) location.get("settings_json")).contains("\"workerGatewayAudience\":\"file.eqmemory.cn\"");

            // 两批导入里的同一文件各自保留、bucket 不动；键按旧站 Worker 的规则逐段解码
            assertThat(jdbc.queryForList("""
                    SELECT storage_provider || '|' || bucket_name || '|' || storage_key FROM content.media_asset
                    WHERE id IN (?, ?, ?) ORDER BY id""", String.class, WORDPRESS_COPY, ATTACHED_COPY, ENCODED))
                    .containsExactly("r2-legacy|wordpress|uploads/2023/10/图 1.png",
                            "r2-legacy||uploads/2023/10/图 1.png",
                            "r2-legacy|wordpress|uploads/2023/10/成片(1).mp4");
            assertThat(jdbc.queryForObject("SELECT version FROM content.media_asset WHERE id = ?", Long.class, WORDPRESS_COPY)).isEqualTo(1);
            // 网关只按对象键读桶：导入时补的占位对象 ID 不能留着（带着它的资产会被交付端拒绝）
            assertThat(jdbc.queryForList("SELECT provider_object_id FROM content.media_asset WHERE storage_provider = 'r2-legacy'",
                    String.class)).isNotEmpty().containsOnlyNulls();
            assertThat(jdbc.queryForObject("SELECT storage_provider FROM content.media_asset WHERE id = ?", String.class, OUTSIDE))
                    .isEqualTo("LEGACY_REMOTE");

            // 正文：<img> 与 data-full-url 用挂在作品下的那一行；视频嵌入也换成站内地址；纯文字提及不动
            String body = jdbc.queryForObject("SELECT body_html FROM content.article WHERE id = ?", String.class, ARTICLE);
            long fresh = assetIdByKey(jdbc, "uploads/2023/10/new.jpg");
            assertThat(body).isEqualTo("""
                    <p><img src="%1$s" data-full-url="%1$s"></p><p><img src="%2$s"></p>\
                    <div class="dplayer" data-video-url="%3$s"></div><p>原地址 https://cdn.eqmemory.cn/uploads/2023/10/text.png</p>"""
                    .formatted(site(ATTACHED_COPY), site(fresh), site(ENCODED)));
            assertThat(jdbc.queryForMap("SELECT owner_id, media_kind, mime_type, bucket_name, publicly_readable FROM content.media_asset WHERE id = ?", fresh))
                    .containsEntry("owner_id", AUTHOR).containsEntry("media_kind", "IMAGE").containsEntry("mime_type", "image/jpeg")
                    .containsEntry("bucket_name", "eypabucket").containsEntry("publicly_readable", false);
            // 只有 <img> 里的图按原生规则登记成正文插图，按出现先后
            assertThat(jdbc.queryForList("""
                    SELECT asset_id FROM content.article_asset WHERE article_id = ? AND asset_role = 'BODY_IMAGE' ORDER BY position""",
                    Long.class, ARTICLE)).containsExactly(ATTACHED_COPY, fresh);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM content.article_media WHERE article_id = ? AND role = 'BODY_IMAGE'",
                    Long.class, ARTICLE)).isEqualTo(2);
            assertThat(jdbc.queryForObject("SELECT updated_at FROM content.article WHERE id = ?", Timestamp.class, ARTICLE)).isEqualTo(EDITED);

            long chapterImage = assetIdByKey(jdbc, "uploads/2023/10/插图.png");
            assertThat(jdbc.queryForObject("SELECT body_html FROM content.literature_chapter WHERE id = ?", String.class, CHAPTER))
                    .isEqualTo("<p><img src=\"" + site(chapterImage) + "\"></p>");
            assertThat(jdbc.queryForList("SELECT asset_id FROM content.literature_chapter_image WHERE chapter_id = ?", Long.class, CHAPTER))
                    .containsExactly(chapterImage);

            // 公开处：头像、横幅、论坛封面/预览/正文换成站内地址，资产公开可读
            long avatar = assetIdByKey(jdbc, "uploads/2023/10/avatar.png");
            assertThat(jdbc.queryForMap("SELECT avatar, banner FROM identity.user_account WHERE id = ?", MEMBER))
                    .containsEntry("avatar", site(avatar)).containsEntry("banner", site(BANNER));
            assertThat(jdbc.queryForMap("SELECT owner_id, publicly_readable FROM content.media_asset WHERE id = ?", avatar))
                    .containsEntry("owner_id", MEMBER).containsEntry("publicly_readable", true);
            long forumImage = assetIdByKey(jdbc, "uploads/2023/10/forum.png");
            assertThat(jdbc.queryForMap("SELECT cover_image, content_html, array_to_string(preview_images, ',') AS previews "
                    + "FROM forum.topic WHERE id = ?", TOPIC))
                    .containsEntry("cover_image", site(forumImage))
                    .containsEntry("content_html", "<p><img src=\"" + site(forumImage) + "\"></p>")
                    .containsEntry("previews", site(forumImage) + ",https://example.org/kept.png");
            assertThat(jdbc.queryForList("SELECT publicly_readable FROM content.media_asset WHERE id IN (?, ?)", Boolean.class, forumImage, BANNER))
                    .containsOnly(true);
            // 作者正文里用了别人名下的文件：给作者补一条自己名下的资产（再保存时正文图必须属于作者）；
            // 公开处用的还是那条不挂在作品下的原资产
            long authorsCopy = jdbc.queryForObject("""
                    SELECT id FROM content.media_asset
                    WHERE storage_provider = 'r2-legacy' AND storage_key = 'uploads/2023/10/shared.png' AND owner_id = ?""",
                    Long.class, AUTHOR);
            assertThat(jdbc.queryForObject("SELECT body_html FROM content.article WHERE id = ?", String.class, BORROWING))
                    .isEqualTo("<p><img src=\"" + site(authorsCopy) + "\"></p>");
            assertThat(jdbc.queryForList("SELECT asset_id FROM content.article_asset WHERE article_id = ? AND asset_role = 'BODY_IMAGE'",
                    Long.class, BORROWING)).containsExactly(authorsCopy);
            assertThat(jdbc.queryForMap("SELECT bucket_name, publicly_readable FROM content.media_asset WHERE id = ?", authorsCopy))
                    .containsEntry("bucket_name", "eypabucket").containsEntry("publicly_readable", false);
            assertThat(jdbc.queryForObject("SELECT content_html FROM forum.reply WHERE id = 9895252", String.class))
                    .isEqualTo("<p><img src=\"" + site(MEMBERS_UPLOAD) + "\"></p>");
            assertThat(jdbc.queryForObject("SELECT publicly_readable FROM content.media_asset WHERE id = ?", Boolean.class, MEMBERS_UPLOAD)).isTrue();

            // 同时挂在受限作品下的素材，哪怕被公开处引用也不放开
            assertThat(jdbc.queryForObject("SELECT publicly_readable FROM content.media_asset WHERE id = ?", Boolean.class, RESTRICTED_COVER)).isFalse();

            assertThat(jdbc.queryForObject("""
                    SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conname = 'ck_product_evaluation_image_url'""", String.class))
                    .contains("/api/content/media-assets/");
        }
    }

    @Test
    void keepsAGatewayLocationThatWasAlreadyConfigured() {
        try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            DataSource source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            Flyway.configure().dataSource(source).target("94").load().migrate();
            JdbcTemplate jdbc = new JdbcTemplate(source);
            jdbc.update("""
                    INSERT INTO system.storage_location (location_code, display_name, provider_kind, delivery_mode, delivery_base_url,
                                                         settings_json, encrypted_secrets)
                    VALUES ('r2-legacy', '本机', 'r2-binding', 'worker-gateway', '/media', '{"bucket":"eypabucket"}', 'v1.sealed')""");

            Flyway.configure().dataSource(source).target("95").load().migrate();

            assertThat(jdbc.queryForMap("SELECT delivery_base_url, encrypted_secrets FROM system.storage_location WHERE location_code = 'r2-legacy'"))
                    .containsEntry("delivery_base_url", "/media").containsEntry("encrypted_secrets", "v1.sealed");
        }
    }

    private static void seed(JdbcTemplate jdbc) {
        user(jdbc, AUTHOR, null, null);
        user(jdbc, MEMBER, CDN + "avatar.png", CDN + "banner.png");
        asset(jdbc, WORDPRESS_COPY, AUTHOR, "wordpress", CDN + "图 1.png");
        asset(jdbc, ATTACHED_COPY, AUTHOR, "", CDN + "图 1.png");
        asset(jdbc, ENCODED, AUTHOR, "wordpress", CDN + "%E6%88%90%E7%89%87%281%29.mp4");
        asset(jdbc, OUTSIDE, AUTHOR, "", "https://example.org/outside.jpg");
        asset(jdbc, RESTRICTED_COVER, AUTHOR, "wordpress", CDN + "restricted.png");
        asset(jdbc, BANNER, MEMBER, "wordpress", CDN + "banner.png");
        asset(jdbc, MEMBERS_UPLOAD, MEMBER, "wordpress", CDN + "shared.png");

        article(jdbc, ARTICLE, "GALLERY", "GENERAL", """
                <p><img src="%1$s图 1.png" data-full-url="%1$s图 1.png"></p><p><img src="%1$snew.jpg"></p>\
                <div class="dplayer" data-video-url="%1$s%%E6%%88%%90%%E7%%89%%87%%281%%29.mp4"></div>\
                <p>原地址 https://cdn.eqmemory.cn/uploads/2023/10/text.png</p>""".formatted(CDN));
        // 同一文件的两行里，挂在作品下的那行（封面）才是正文该用的
        jdbc.update("UPDATE content.article SET cover_asset_id = ? WHERE id = ?", ATTACHED_COPY, ARTICLE);
        jdbc.update("UPDATE content.article SET updated_at = ? WHERE id = ?", EDITED, ARTICLE);

        article(jdbc, NOVEL, "LITERATURE", "GENERAL", "");
        jdbc.update("INSERT INTO content.literature_article (article_id) VALUES (?)", NOVEL);
        jdbc.update("""
                INSERT INTO content.literature_chapter (id, article_id, position, title, body_html)
                VALUES (?, ?, 0, '第一章', ?)""", CHAPTER, NOVEL, "<p><img src=\"" + CDN + "插图.png\"></p>");

        article(jdbc, BORROWING, "GALLERY", "GENERAL", "<p><img src=\"" + CDN + "shared.png\"></p>");

        article(jdbc, RESTRICTED, "GALLERY", "ADULT", "");
        jdbc.update("UPDATE content.article SET cover_asset_id = ? WHERE id = ?", RESTRICTED_COVER, RESTRICTED);

        jdbc.update("INSERT INTO forum.board (id, slug, name) VALUES (9895001, 'v95-board', '旧站版块')");
        jdbc.update("""
                INSERT INTO forum.topic (id, board_id, author_id, title, content_html, cover_image, preview_images, published_at)
                VALUES (?, 9895001, ?, '旧站帖子', ?, ?, ARRAY[?, 'https://example.org/kept.png'], now())""",
                TOPIC, MEMBER, "<p><img src=\"" + CDN + "forum.png\"></p>", CDN + "forum.png", CDN + "forum.png");
        jdbc.update("""
                INSERT INTO forum.reply (id, topic_id, author_id, content_html, floor_no) VALUES (9895251, ?, ?, ?, 1)""",
                TOPIC, MEMBER, "<p><img src=\"" + CDN + "restricted.png\"></p>");
        jdbc.update("""
                INSERT INTO forum.reply (id, topic_id, author_id, content_html, floor_no) VALUES (9895252, ?, ?, ?, 2)""",
                TOPIC, MEMBER, "<p><img src=\"" + CDN + "shared.png\"></p>");
    }

    private static void user(JdbcTemplate jdbc, long id, String avatar, String banner) {
        jdbc.update("""
                INSERT INTO identity.user_account(id, username, password, role, status, avatar, banner, created_at, updated_at, version, token_version)
                VALUES (?, ?, 'x', 'USER', 1, ?, ?, now(), now(), 0, 0)
                """, id, "v95-" + id, avatar, banner);
    }

    private static void asset(JdbcTemplate jdbc, long id, long owner, String bucket, String url) {
        // 与开发库一致：wordpress 那批导入带着占位的 provider_object_id（'MEDIA:' || id）
        jdbc.update("""
                INSERT INTO content.media_asset (id, owner_id, storage_provider, bucket_name, storage_key, provider_object_id,
                                                 media_kind, mime_type, byte_size, sha256, status)
                VALUES (?, ?, 'LEGACY_REMOTE', ?, ?, CASE WHEN ? = 'wordpress' THEN 'MEDIA:' || ? END,
                        'IMAGE', 'image/png', 0, repeat('0', 64), 'READY')
                """, id, owner, bucket, url, bucket, id);
    }

    private static void article(JdbcTemplate jdbc, long id, String type, String rating, String body) {
        jdbc.update("""
                INSERT INTO content.article (id, author_id, article_type, status, visibility, content_rating, title, body_html, published_at)
                VALUES (?, ?, ?, 'PUBLISHED', 'PUBLIC', ?, '旧站作品', ?, now())
                """, id, AUTHOR, type, rating, body);
    }

    private static long assetIdByKey(JdbcTemplate jdbc, String key) {
        List<Long> ids = jdbc.queryForList("SELECT id FROM content.media_asset WHERE storage_provider = 'r2-legacy' AND storage_key = ?", Long.class, key);
        assertThat(ids).as("asset for %s", key).hasSize(1);
        return ids.getFirst();
    }

    private static String site(long assetId) {
        return "/api/content/media-assets/" + assetId + "/content";
    }
}
