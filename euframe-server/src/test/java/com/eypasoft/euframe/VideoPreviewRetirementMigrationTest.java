package com.eypasoft.euframe;

import com.eypasoft.euframe.testsupport.PostgresTestImage;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;

class VideoPreviewRetirementMigrationTest {
    @Test
    void removesUnusedFlagWithoutChangingEpisodesOrDownloadPermissions() {
        try (var postgres = new PostgreSQLContainer<>(PostgresTestImage.NAME)) {
            postgres.start();
            var source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            Flyway.configure().dataSource(source).target("113").load().migrate();
            var jdbc = new JdbcTemplate(source);
            jdbc.update("""
                    INSERT INTO identity.user_account(id,username,password,role,status,created_at,updated_at)
                    VALUES (991401,'preview-retirement','x','USER',1,now(),now())
                    """);
            jdbc.update("""
                    INSERT INTO content.media_asset(id,owner_id,storage_location_code,storage_key,original_filename,
                        media_kind,mime_type,byte_size,status)
                    VALUES (991402,991401,'s3','preview-retirement/video','video.mp4','VIDEO','video/mp4',100,'READY')
                    """);
            jdbc.update("""
                    INSERT INTO content.article(id,author_id,article_type,status,visibility,title,published_at)
                    VALUES (991403,991401,'VIDEO','PUBLISHED','PUBLIC','Video',now())
                    """);
            jdbc.update("INSERT INTO content.video_article(article_id) VALUES (991403)");
            jdbc.update("""
                    INSERT INTO content.video_episode(id,article_id,title,position,video_asset_id,is_preview)
                    VALUES (991404,991403,'First',0,991402,true),(991405,991403,'Second',1,991402,false)
                    """);
            jdbc.update("INSERT INTO content.article_download(article_id,asset_id,policy) VALUES (991403,991402,'PASS')");
            var episodes = jdbc.queryForList("SELECT to_jsonb(e)-'is_preview' AS row FROM content.video_episode e ORDER BY id");
            var media = jdbc.queryForList("SELECT * FROM content.article_media ORDER BY source_kind,source_id");
            var downloads = jdbc.queryForList("SELECT * FROM content.article_download ORDER BY id");
            long revision = jdbc.queryForObject("SELECT revision FROM system.cache_revision WHERE cache_name='content-article'", Long.class);

            // Assert the retirement migration independently of later cache revision changes.
            Flyway.configure().dataSource(source).target("114").load().migrate();

            assertThat(jdbc.queryForObject("""
                    SELECT count(*) FROM information_schema.columns
                    WHERE table_schema='content' AND table_name='video_episode' AND column_name='is_preview'
                    """, Integer.class)).isZero();
            assertThat(jdbc.queryForList("SELECT to_jsonb(e) AS row FROM content.video_episode e ORDER BY id")).isEqualTo(episodes);
            assertThat(jdbc.queryForList("SELECT * FROM content.article_media ORDER BY source_kind,source_id")).isEqualTo(media);
            assertThat(jdbc.queryForList("SELECT * FROM content.article_download ORDER BY id")).isEqualTo(downloads);
            assertThat(jdbc.queryForObject("SELECT revision FROM system.cache_revision WHERE cache_name='content-article'", Long.class))
                    .isEqualTo(revision + 1);
        }
    }
}
