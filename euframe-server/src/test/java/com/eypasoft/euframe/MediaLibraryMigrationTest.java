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

class MediaLibraryMigrationTest {
    @Test
    void backfillsExistingRevisionsAndSiteImagesBeforeEnablingLibraryDeletion() {
        try (var postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            var source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            Flyway.configure().dataSource(source).target("102").load().migrate();
            var jdbc = new JdbcTemplate(source);
            jdbc.update("""
                    INSERT INTO identity.user_account(id,username,password,role,status,avatar,created_at,updated_at)
                    VALUES(9948001,'library-upgrade','test','USER',1,'/api/content/media-assets/9948101/content',now(),now())
                    """);
            jdbc.update("""
                    INSERT INTO content.media_asset(id,owner_id,storage_location_code,bucket_name,storage_key,
                        original_filename,media_kind,mime_type,byte_size,status,publicly_readable)
                    VALUES(9948101,9948001,'local','','upgrade.png','upgrade.png','IMAGE','image/png',68,'READY',true)
                    """);
            jdbc.update("""
                    INSERT INTO content.article(id,author_id,article_type,status,title)
                    VALUES(9948201,9948001,'GALLERY','DRAFT','升级测试')
                    """);
            jdbc.update("""
                    INSERT INTO content.article_revision(article_id,status,content)
                    VALUES(9948201,'DRAFT','{"coverAssetId":"9948101","content":{"images":[{"imageAssetId":9948101}]}}'::jsonb)
                    """);
            jdbc.update("""
                    INSERT INTO theme.user_theme(user_id,schema_version,settings)
                    VALUES(9948001,1,'{"background":{"image":{"url":"/api/content/media-assets/9948101/content"}}}'::jsonb)
                    """);
            jdbc.update("""
                    INSERT INTO forum.topic(id,board_id,author_id,title,content_html,preview_images,published_at)
                    SELECT 9948301,id,9948001,'升级测试','<p>图片</p>',
                        ARRAY['/api/content/media-assets/9948101/content','/api/content/media-assets/9948101/content'],now()
                    FROM forum.board ORDER BY id LIMIT 1
                    """);

            Flyway.configure().dataSource(source).load().migrate();

            assertThat(jdbc.queryForObject("SELECT count(*) FROM content.article_revision_media WHERE asset_id=9948101", Integer.class)).isEqualTo(1);
            assertThat(jdbc.queryForList("SELECT source_kind FROM content.site_media_reference WHERE asset_id=9948101", String.class))
                    .containsExactlyInAnyOrder("identity.user_account", "theme.user_theme", "forum.topic");
            assertThatThrownBy(() -> jdbc.update("UPDATE content.media_asset SET status='DELETED' WHERE id=9948101"))
                    .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("Referenced files cannot be deleted");

            jdbc.update("DELETE FROM content.article_revision WHERE article_id=9948201");
            jdbc.update("UPDATE identity.user_account SET avatar=NULL WHERE id=9948001");
            jdbc.update("DELETE FROM theme.user_theme WHERE user_id=9948001");
            jdbc.update("UPDATE forum.topic SET preview_images='{}'::text[] WHERE id=9948301");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM content.site_media_reference WHERE asset_id=9948101", Integer.class)).isZero();
            assertThat(jdbc.update("UPDATE content.media_asset SET status='DELETED' WHERE id=9948101")).isEqualTo(1);
        }
    }
}
