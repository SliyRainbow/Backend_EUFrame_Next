package com.eypasoft.euframe;

import com.eypasoft.euframe.testsupport.PostgresTestImage;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CanonicalMediaRoutesMigrationTest {
    @Test
    void updatesStoredUrlsAndReferenceIndexesWithoutMovingOrPublishingFiles() {
        try (var postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            var source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            Flyway.configure().dataSource(source).target("138").load().migrate();
            var jdbc = new JdbcTemplate(source);
            String oldUrl = "/api/content/media-assets/9948101/content";
            String url = "/api/v1/media/9948101/content";
            jdbc.update("""
                    INSERT INTO identity.user_account(id,username,password,role,status,created_at,updated_at)
                    VALUES(9948001,'canonical-media','test','USER',1,now(),now())
                    """);
            jdbc.update("""
                    INSERT INTO content.media_asset(id,owner_id,storage_location_code,bucket_name,storage_key,
                        original_filename,media_kind,mime_type,byte_size,status,publicly_readable)
                    VALUES(9948101,9948001,'local','','private/original.png','original.png','IMAGE','image/png',68,'READY',false)
                    """);
            jdbc.update("UPDATE identity.user_account SET avatar=? WHERE id=9948001", oldUrl);
            jdbc.update("""
                    INSERT INTO content.article(id,author_id,article_type,status,title,body_html)
                    VALUES(9948201,9948001,'LITERATURE','DRAFT','Migration test',?)
                    """, "<img src=\"" + oldUrl + "\">");
            jdbc.update("""
                    INSERT INTO content.article_revision(article_id,status,content)
                    VALUES(9948201,'DRAFT',jsonb_build_object('bodyHtml', CAST(? AS text)))
                    """, "<img src=\"" + oldUrl + "\">");
            jdbc.update("""
                    INSERT INTO theme.user_theme(user_id,schema_version,settings)
                    VALUES(9948001,1,jsonb_build_object('image',CAST(? AS text),'external',CAST(? AS text)))
                    """, oldUrl, "https://external.example" + oldUrl);
            jdbc.update("""
                    INSERT INTO forum.topic(id,board_id,author_id,title,content_html,preview_images,published_at)
                    SELECT 9948301,id,9948001,'Migration test','<p>Image</p>',ARRAY[?,?],now()
                    FROM forum.board ORDER BY id LIMIT 1
                    """, oldUrl, oldUrl);
            jdbc.update("""
                    INSERT INTO system.storage_location(location_code,display_name,provider_kind,delivery_mode,settings_json)
                    VALUES('unused-experiment','Unused experiment','123pan','provider-presign','{}')
                    """);
            var asset = jdbc.queryForMap("SELECT * FROM content.media_asset WHERE id=9948101");
            var revision = jdbc.queryForMap("SELECT created_at,updated_at FROM content.article_revision WHERE article_id=9948201");
            var references = jdbc.queryForList("SELECT * FROM content.site_media_reference WHERE asset_id=9948101 ORDER BY source_kind");
            var flyway = Flyway.configure().dataSource(source).load();
            flyway.migrate();

            assertThat(jdbc.queryForObject("SELECT avatar FROM identity.user_account WHERE id=9948001", String.class)).isEqualTo(url);
            assertThat(jdbc.queryForObject("SELECT body_html FROM content.article WHERE id=9948201", String.class)).contains(url).doesNotContain(oldUrl);
            assertThat(jdbc.queryForObject("SELECT content->>'bodyHtml' FROM content.article_revision WHERE article_id=9948201", String.class))
                    .contains(url).doesNotContain(oldUrl);
            assertThat(jdbc.queryForObject("SELECT settings->>'image' FROM theme.user_theme WHERE user_id=9948001", String.class)).isEqualTo(url);
            assertThat(jdbc.queryForObject("SELECT settings->>'external' FROM theme.user_theme WHERE user_id=9948001", String.class))
                    .isEqualTo("https://external.example" + oldUrl);
            assertThat(jdbc.queryForObject("SELECT preview_images[1] FROM forum.topic WHERE id=9948301", String.class)).isEqualTo(url);
            assertThat(jdbc.queryForMap("SELECT * FROM content.media_asset WHERE id=9948101")).isEqualTo(asset);
            assertThat(jdbc.queryForMap("SELECT created_at,updated_at FROM content.article_revision WHERE article_id=9948201")).isEqualTo(revision);
            assertThat(jdbc.queryForList("SELECT * FROM content.site_media_reference WHERE asset_id=9948101 ORDER BY source_kind")).isEqualTo(references);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM content.article_revision_media WHERE asset_id=9948101", Integer.class)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM system.storage_location WHERE provider_kind='123pan'", Integer.class)).isZero();
            assertThat(jdbc.queryForList("SELECT asset_id FROM content.site_media_asset_ids(?)", Long.class, oldUrl)).isEmpty();
            assertThat(jdbc.queryForList("SELECT asset_id FROM content.site_media_asset_ids(?)", Long.class, url)).containsExactly(9948101L);
            assertThatThrownBy(() -> jdbc.update("UPDATE content.media_asset SET status='DELETED' WHERE id=9948101"))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThat(flyway.migrate().migrationsExecuted).isZero();
        }
    }
}
