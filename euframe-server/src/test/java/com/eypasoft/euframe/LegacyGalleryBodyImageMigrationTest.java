package com.eypasoft.euframe;

import com.eypasoft.euframe.testsupport.PostgresTestImage;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 老图集正文图片的两步整理：V77 处理没有结构化图片的图集，V78 处理已有结构化图片、正文又放了一遍图的图集。
 * 每个用例先迁到目标版本的前一版播种老数据，再继续迁移。
 */
class LegacyGalleryBodyImageMigrationTest {
    private static final long AUTHOR = 9_872_001L;
    private static final long UPLOADER = 9_872_002L;
    private static final long GALLERY = 9_872_101L;
    private static final long STRUCTURED_GALLERY = 9_872_102L;
    private static final long LITERATURE = 9_872_103L;
    private static final long AUTHOR_ASSET = 9_872_201L;
    private static final long UPLOADER_ASSET = 9_872_202L;
    private static final long STRUCTURED_ASSET = 9_872_203L;
    private static final long SECOND_STRUCTURED_ASSET = 9_872_205L;
    private static final String CDN = "https://cdn.eqmemory.cn/uploads/2023/10/";

    @Test
    void movesBodyImagesIntoTheGalleryWithAuthorOwnedAssetsAndCleansTheDescription() {
        try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            var source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            Flyway.configure().dataSource(source).target("76").load().migrate();
            var jdbc = new JdbcTemplate(source);
            seedAccountsAndAssets(jdbc);
            gallery(jdbc, GALLERY, """
                    <p>第一次板绘，约 5h</p>\
                    <p><img src="%1$sfirst-677x1024.png" alt="first" data-full-url="%1$sfirst.png" /></p>\
                    <p>第二张</p><a href="%1$ssecond.jpg"><img src="%1$ssecond.jpg" alt="second"></a>\
                    <img src="%1$sthird.webp" />""".formatted(CDN));
            gallery(jdbc, STRUCTURED_GALLERY, "<p><img src=\"" + CDN + "kept.png\"></p>");
            jdbc.update("INSERT INTO content.gallery_image (article_id, image_asset_id, position) VALUES (?, ?, 0)",
                    STRUCTURED_GALLERY, STRUCTURED_ASSET);
            article(jdbc, LITERATURE, "LITERATURE", "<p>插图<img src=\"" + CDN + "first.png\"></p>");

            Flyway.configure().dataSource(source).target("77").load().migrate();

            List<Long> images = jdbc.queryForList(
                    "SELECT image_asset_id FROM content.gallery_image WHERE article_id = ? ORDER BY position", Long.class, GALLERY);
            assertThat(images).hasSize(3);
            // 作者名下已有的原图直接复用；别人名下的同地址资产不拿来用，给作者补一条
            assertThat(images.getFirst()).isEqualTo(AUTHOR_ASSET);
            assertThat(images.get(1)).isNotEqualTo(UPLOADER_ASSET);
            assertThat(jdbc.queryForList("""
                    SELECT owner_id FROM content.media_asset WHERE id IN (?, ?)
                    """, Long.class, images.get(1), images.get(2))).containsOnly(AUTHOR);
            assertThat(jdbc.queryForObject("SELECT mime_type FROM content.media_asset WHERE id = ?", String.class, images.get(2)))
                    .isEqualTo("image/webp");
            assertThat(jdbc.queryForObject("SELECT metadata ->> 'source' FROM content.media_asset WHERE id = ?", String.class, images.get(1)))
                    .isEqualTo("gallery_body_image");
            assertThat(jdbc.queryForObject("""
                    SELECT count(*) FROM content.article_media WHERE article_id = ? AND role = 'GALLERY_IMAGE'
                    """, Long.class, GALLERY)).isEqualTo(3);

            assertThat(jdbc.queryForObject("SELECT body_html FROM content.article WHERE id = ?", String.class, GALLERY))
                    .isEqualTo("<p>第一次板绘，约 5h</p><p>第二张</p>");
            assertThat(jdbc.queryForObject("SELECT version FROM content.article WHERE id = ?", Long.class, GALLERY)).isEqualTo(1);

            // 已有结构化图片的图集、别的品类都不动
            assertThat(jdbc.queryForObject("SELECT body_html FROM content.article WHERE id = ?", String.class, STRUCTURED_GALLERY))
                    .contains("<img");
            assertThat(jdbc.queryForObject("SELECT body_html FROM content.article WHERE id = ?", String.class, LITERATURE))
                    .contains("<img");
        }
    }

    @Test
    void rollsBackWhenTheAuthorCannotOwnAnAssetForAnImage() {
        try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            var source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            Flyway.configure().dataSource(source).target("76").load().migrate();
            var jdbc = new JdbcTemplate(source);
            seedAccountsAndAssets(jdbc);
            // 空 bucket 下同地址已被别人占用：补不了归作者的记录
            asset(jdbc, 9_872_204L, UPLOADER, "", CDN + "taken.png");
            gallery(jdbc, GALLERY, "<p><img src=\"" + CDN + "taken.png\"></p>");

            assertThatThrownBy(() -> Flyway.configure().dataSource(source).target("77").load().migrate())
                    .isInstanceOf(FlywayException.class)
                    .hasMessageContaining("V77");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM content.gallery_image WHERE article_id = ?", Long.class, GALLERY))
                    .isZero();
            assertThat(jdbc.queryForObject("SELECT body_html FROM content.article WHERE id = ?", String.class, GALLERY))
                    .contains("<img");
        }
    }

    @Test
    void dropsBodyImagesAlreadyInTheGalleryAndAppendsTheOthersInBodyOrder() {
        try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            var source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            Flyway.configure().dataSource(source).target("77").load().migrate();
            var jdbc = new JdbcTemplate(source);
            seedAccountsAndAssets(jdbc);
            asset(jdbc, SECOND_STRUCTURED_ASSET, AUTHOR, "wordpress", CDN + "kept-2.png");
            gallery(jdbc, STRUCTURED_GALLERY, """
                    <p>说明</p>\
                    <p><img src="%1$skept-677x1024.png" alt="kept" data-full-url="%1$skept.png" /></p>\
                    <a href="%1$skept-2.png"><img src="%1$skept-2.png"></a>\
                    <p><img src="https://example.org/outside.jpg"></p>\
                    <p><img src="%1$sfirst.png"></p><p>结尾</p>""".formatted(CDN));
            jdbc.update("INSERT INTO content.gallery_image (article_id, image_asset_id, position) VALUES (?, ?, 0), (?, ?, 1)",
                    STRUCTURED_GALLERY, STRUCTURED_ASSET, STRUCTURED_GALLERY, SECOND_STRUCTURED_ASSET);
            article(jdbc, LITERATURE, "LITERATURE", "<p>插图<img src=\"" + CDN + "first.png\"></p>");

            Flyway.configure().dataSource(source).target("78").load().migrate();

            List<Long> images = jdbc.queryForList(
                    "SELECT image_asset_id FROM content.gallery_image WHERE article_id = ? ORDER BY position", Long.class, STRUCTURED_GALLERY);
            // 已在图集里的两张不重复加；外站图补一条归作者的资产，作者已有的原图直接复用，按正文顺序排在后面
            assertThat(images).hasSize(4);
            assertThat(images.subList(0, 2)).containsExactly(STRUCTURED_ASSET, SECOND_STRUCTURED_ASSET);
            assertThat(jdbc.queryForObject("SELECT storage_key FROM content.media_asset WHERE id = ?", String.class, images.get(2)))
                    .isEqualTo("https://example.org/outside.jpg");
            assertThat(jdbc.queryForObject("SELECT owner_id FROM content.media_asset WHERE id = ?", Long.class, images.get(2)))
                    .isEqualTo(AUTHOR);
            assertThat(images.get(3)).isEqualTo(AUTHOR_ASSET);
            assertThat(jdbc.queryForList(
                    "SELECT position FROM content.gallery_image WHERE article_id = ? ORDER BY position", Integer.class, STRUCTURED_GALLERY))
                    .containsExactly(0, 1, 2, 3);
            assertThat(jdbc.queryForObject("""
                    SELECT count(*) FROM content.article_media WHERE article_id = ? AND role = 'GALLERY_IMAGE'
                    """, Long.class, STRUCTURED_GALLERY)).isEqualTo(4);

            assertThat(jdbc.queryForObject("SELECT body_html FROM content.article WHERE id = ?", String.class, STRUCTURED_GALLERY))
                    .isEqualTo("<p>说明</p><p>结尾</p>");
            assertThat(jdbc.queryForObject("SELECT version FROM content.article WHERE id = ?", Long.class, STRUCTURED_GALLERY)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT body_html FROM content.article WHERE id = ?", String.class, LITERATURE))
                    .contains("<img");
        }
    }

    @Test
    void rollsBackTheDuplicateCleanupWhenAnExtraImageCannotBeOwnedByTheAuthor() {
        try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            var source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            Flyway.configure().dataSource(source).target("77").load().migrate();
            var jdbc = new JdbcTemplate(source);
            seedAccountsAndAssets(jdbc);
            asset(jdbc, 9_872_204L, UPLOADER, "", CDN + "taken.png");
            gallery(jdbc, STRUCTURED_GALLERY, "<p><img src=\"" + CDN + "kept.png\"><img src=\"" + CDN + "taken.png\"></p>");
            jdbc.update("INSERT INTO content.gallery_image (article_id, image_asset_id, position) VALUES (?, ?, 0)",
                    STRUCTURED_GALLERY, STRUCTURED_ASSET);

            assertThatThrownBy(() -> Flyway.configure().dataSource(source).target("78").load().migrate())
                    .isInstanceOf(FlywayException.class)
                    .hasMessageContaining("V78");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM content.gallery_image WHERE article_id = ?", Long.class, STRUCTURED_GALLERY))
                    .isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT body_html FROM content.article WHERE id = ?", String.class, STRUCTURED_GALLERY))
                    .contains("<img");
        }
    }

    private static void seedAccountsAndAssets(JdbcTemplate jdbc) {
        for (long user : new long[]{AUTHOR, UPLOADER}) {
            jdbc.update("""
                    INSERT INTO identity.user_account(id, username, password, role, status, created_at, updated_at, version, token_version)
                    VALUES (?, ?, 'x', 'USER', 1, now(), now(), 0, 0)
                    """, user, "v77-" + user);
        }
        asset(jdbc, AUTHOR_ASSET, AUTHOR, "", CDN + "first.png");
        asset(jdbc, UPLOADER_ASSET, UPLOADER, "wordpress", CDN + "second.jpg");
        asset(jdbc, STRUCTURED_ASSET, AUTHOR, "wordpress", CDN + "kept.png");
    }

    private static void asset(JdbcTemplate jdbc, long id, long owner, String bucket, String url) {
        jdbc.update("""
                INSERT INTO content.media_asset (id, owner_id, storage_provider, bucket_name, storage_key, media_kind, mime_type,
                                                 byte_size, sha256, status)
                VALUES (?, ?, 'LEGACY_REMOTE', ?, ?, 'IMAGE', 'image/png', 0, repeat('0', 64), 'READY')
                """, id, owner, bucket, url);
    }

    private static void gallery(JdbcTemplate jdbc, long id, String body) {
        article(jdbc, id, "GALLERY", body);
        jdbc.update("INSERT INTO content.gallery_article (article_id) VALUES (?)", id);
    }

    private static void article(JdbcTemplate jdbc, long id, String type, String body) {
        jdbc.update("""
                INSERT INTO content.article (id, author_id, article_type, status, visibility, title, body_html, published_at)
                VALUES (?, ?, ?, 'PUBLISHED', 'PUBLIC', '老图集', ?, now())
                """, id, AUTHOR, type, body);
    }
}
