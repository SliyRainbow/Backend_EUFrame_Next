package com.eypasoft.euframe;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.core.env.Environment;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.context.TestPropertySource;

/** Explicit opt-in browser suite: mvn -Dtest=LiveBrowserSmokeIT -Deuframe.frontend=... test. */
@TestPropertySource(properties = "app.security.allowed-origins=http://127.0.0.1:3198")
class LiveBrowserSmokeIT extends SessionHttpIntegrationTest {
    @TempDir Path mediaRoot;
    private final JdbcTemplate jdbc;
    private final Environment environment;

    @Autowired
    LiveBrowserSmokeIT(JdbcTemplate jdbc, Environment environment) {
        this.jdbc = jdbc;
        this.environment = environment;
    }

    @Test
    void frontendUsesActualBackendForListDetailAndMusicFlows() throws Exception {
        String frontendProperty = System.getProperty("euframe.frontend");
        assertThat(frontendProperty).as("Explicit frontend checkout required for browser suite").isNotBlank();
        Path frontend = Path.of(frontendProperty).toAbsolutePath().normalize();
        assertThat(Files.isRegularFile(frontend.resolve("package.json"))).isTrue();
        Files.createDirectories(frontend.resolve("target"));
        seed();
        boolean windows = System.getProperty("os.name").toLowerCase().contains("win");
        var command = windows ? List.of("cmd.exe", "/d", "/c", "npm.cmd", "run", "test:e2e", "--", "--workers=1")
                : List.of("npm", "run", "test:e2e", "--", "--workers=1");
        var builder = new ProcessBuilder(command).directory(frontend.toFile()).redirectErrorStream(true)
                .redirectOutput(frontend.resolve("target/live-browser.log").toFile());
        builder.environment().remove("EUFRAME_E2E_BASE_URL");
        builder.environment().put("CI", "1");
        builder.environment().put("PLAYWRIGHT_JSON_OUTPUT_FILE", frontend.resolve("target/live-browser-results.json").toString());
        builder.environment().put("EUFRAME_E2E_LIVE_BACKEND", "1");
        builder.environment().put("EUFRAME_E2E_PORT", "3198");
        builder.environment().put("NUXT_API_PROXY_TARGET", "http://127.0.0.1:" + port);
        builder.environment().put("NUXT_PUBLIC_WS_BASE", "http://127.0.0.1:" + port);
        builder.environment().put("NUXT_PUBLIC_SITE_URL", "http://127.0.0.1:3198");
        var process = builder.start();
        try {
            assertThat(process.waitFor(10, java.util.concurrent.TimeUnit.MINUTES)).as("Browser suite timeout").isTrue();
            assertThat(process.exitValue()).as("Browser output: target/live-browser.log").isZero();
            assertThat(jdbc.queryForObject("""
                    SELECT count(*) FROM content.lyrics_credit
                    WHERE lyrics_id=975401 AND credited_name='Fixture translator'
                    """, Integer.class)).isEqualTo(1);
        } finally {
            if (process.isAlive()) {
                process.descendants().forEach(ProcessHandle::destroy);
                process.destroy();
            }
        }
    }

    private void seed() throws Exception {
        Path media = Files.createDirectories(mediaRoot.resolve("browser"));
        Files.write(media.resolve("cover.png"), java.util.Base64.getDecoder()
                .decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jp1sAAAAASUVORK5CYII="));
        Files.write(media.resolve("probe.mp4"), new byte[]{0, 0, 0, 12, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm'});
        // PCM silence is generated in the test instead of relying on any external music server.
        var wav = java.nio.ByteBuffer.allocate(44 + 16000).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        wav.put("RIFF".getBytes(java.nio.charset.StandardCharsets.US_ASCII)).putInt(36 + 16000)
                .put("WAVEfmt ".getBytes(java.nio.charset.StandardCharsets.US_ASCII)).putInt(16).putShort((short) 1)
                .putShort((short) 1).putInt(8000).putInt(16000).putShort((short) 2).putShort((short) 16)
                .put("data".getBytes(java.nio.charset.StandardCharsets.US_ASCII)).putInt(16000);
        Files.write(media.resolve("probe.wav"), wav.array());
        jdbc.update("UPDATE system.storage_location SET settings_json=?,updated_at=CURRENT_TIMESTAMP WHERE location_code='local'",
                new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(java.util.Map.of("root", mediaRoot.toString())));
        jdbc.update("""
                INSERT INTO identity.user_account(id,username,nickname,password,role,status,created_at,updated_at,version,token_version)
                VALUES(975001,'browser-fixture','Browser fixture','x','USER',1,now(),now(),0,0)
                """);
        jdbc.update("UPDATE identity.user_account SET password=? WHERE id=975001",
                new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder().encode("FixturePassword1234"));
        jdbc.update("""
                INSERT INTO content.media_asset(id,owner_id,storage_location_code,bucket_name,storage_key,original_filename,
                                                media_kind,mime_type,byte_size,sha256,status)
                VALUES(975101,975001,'local','','browser/cover.png','cover.png','IMAGE','image/png',68,repeat('1',64),'READY'),
                      (975102,975001,'local','','browser/probe.mp4','probe.mp4','VIDEO','video/mp4',12,repeat('2',64),'READY'),
                      (975103,975001,'local','','browser/probe.wav','probe.wav','AUDIO','audio/wav',16044,repeat('3',64),'READY')
                """);
        jdbc.update("""
                INSERT INTO content.article(id,author_id,article_type,status,visibility,slug,title,summary,body_html,search_text,
                                            cover_asset_id,content_rating,published_at)
                SELECT 976000+n,975001,'VIDEO','PUBLISHED','PUBLIC','browser-video-'||n,'Browser video '||n,
                    'Browser fixture','<p>Browser fixture article</p>','Browser fixture article',975101,'GENERAL',now()-make_interval(secs=>n)
                FROM generate_series(1,60) n
                """);
        jdbc.update("INSERT INTO content.article_stat(article_id) SELECT id FROM content.article WHERE author_id=975001");
        jdbc.update("INSERT INTO content.video_article(article_id) SELECT id FROM content.article WHERE author_id=975001");
        jdbc.update("""
                INSERT INTO content.video_episode(article_id,video_asset_id,poster_asset_id,title,position,is_preview)
                SELECT id,975102,975101,'Episode',0,false FROM content.article WHERE author_id=975001
                """);
        jdbc.update("""
                INSERT INTO content.article(id,author_id,article_type,status,visibility,slug,title,summary,body_html,search_text,
                                            cover_asset_id,content_rating,published_at)
                VALUES(593,975001,'MUSIC','PUBLISHED','PUBLIC','browser-music','Poniryoshka','Browser music fixture',
                       '<p>Music fixture</p>','Music fixture',975101,'GENERAL',now())
                """);
        jdbc.update("INSERT INTO content.article_stat(article_id) VALUES(593)");
        jdbc.update("INSERT INTO content.music_article(article_id,album_title,album_artist) VALUES(593,'Poniryoshka','Fixture artist')");
        jdbc.update("""
                INSERT INTO content.music_track(article_id,audio_asset_id,cover_asset_id,title,artist,position,track_number)
                VALUES(593,975103,975101,'Poniryoshka One','Fixture artist',0,1),(593,975103,975101,'Poniryoshka Two','Fixture artist',1,2)
                """);
        jdbc.update("""
                INSERT INTO content.article(id,author_id,article_type,status,visibility,title,body_html,search_text,content_rating)
                VALUES(594,975001,'MUSIC','DRAFT','PRIVATE','Editable fixture','','','GENERAL')
                """);
        jdbc.update("INSERT INTO content.article_stat(article_id) VALUES(594)");
        jdbc.update("INSERT INTO content.music_article(article_id,album_artist) VALUES(594,'Fixture artist')");
        jdbc.update("""
                INSERT INTO content.music_track(article_id,audio_asset_id,title,position,track_number)
                VALUES(594,975103,'Editable track',0,1)
                """);
        jdbc.update("""
                INSERT INTO content.music_lyrics(id,track_id,language_tag,lyrics_format,content_text,is_default)
                SELECT 975401,id,'en','PLAIN','Browser fixture lyrics',true
                FROM content.music_track WHERE article_id=594 AND position=0
                """);
        jdbc.update("""
                INSERT INTO content.lyrics_credit(lyrics_id,credited_name,role)
                VALUES(975401,'Fixture translator','TRANSLATOR')
                """);
    }
}
