package com.eypasoft.euframe;

import com.eypasoft.euframe.content.application.port.out.MediaUploadSessionPort;
import com.eypasoft.euframe.objectstorage.InitiateUploadCommand;
import com.eypasoft.euframe.objectstorage.ObjectStorageProviderRegistry;
import com.eypasoft.euframe.objectstorage.StorageObjectRef;
import com.eypasoft.euframe.system.service.StorageLocationAdminService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.core.env.Environment;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/** Explicit opt-in browser suite: mvn -Dtest=LiveBrowserSmokeIT -Deuframe.frontend=... test. */
@TestPropertySource(properties = "app.security.allowed-origins=http://127.0.0.1:3198,http://127.0.0.1:3000")
class LiveBrowserSmokeIT extends ApplicationHttpTestSupport {
    @DynamicPropertySource
    static void browserPolicy(DynamicPropertyRegistry properties) {
        properties.add("app.forum.review-before-publish",
                () -> selectedBrowserSpecs().contains("forum-governance.spec.ts"));
    }
    private static final String R2_LOCATION = "r2-browser-smoke";
    private static final String BROWSER_MEDIA_LOCATION = "browser-fixture-local";
    @TempDir Path mediaRoot;
    private final JdbcTemplate jdbc;
    private final Environment environment;
    private final StorageLocationAdminService locations;
    private final ObjectStorageProviderRegistry providers;
    private final MediaUploadSessionPort uploads;

    @Autowired
    LiveBrowserSmokeIT(JdbcTemplate jdbc, Environment environment, StorageLocationAdminService locations,
                       ObjectStorageProviderRegistry providers, MediaUploadSessionPort uploads) {
        this.jdbc = jdbc;
        this.environment = environment;
        this.locations = locations;
        this.providers = providers;
        this.uploads = uploads;
    }

    @Test
    void frontendUsesActualBackendForListDetailAndMusicFlows(
            @Autowired com.eypasoft.euframe.user.identity.application.AuthService auth,
            @Autowired com.eypasoft.euframe.system.service.SysConfigService settings,
            @Autowired org.springframework.data.redis.core.StringRedisTemplate redis,
            @Autowired com.eypasoft.euframe.user.ledger.application.UserWalletService wallets,
            @Autowired com.eypasoft.euframe.commerce.settlement.application.MerchantSettlementService settlements) throws Exception {
        String frontendProperty = System.getProperty("euframe.frontend");
        assertThat(frontendProperty).as("Explicit frontend checkout required for browser suite").isNotBlank();
        Path frontend = Path.of(frontendProperty).toAbsolutePath().normalize();
        assertThat(Files.isRegularFile(frontend.resolve("package.json"))).isTrue();
        Files.createDirectories(frontend.resolve("target"));
        seed();
        seedSecurityFlows(auth, settings, redis);
        boolean r2Smoke = "true".equals(System.getenv("EUFRAME_R2_SMOKE"));
        List<String> selected = selectedBrowserSpecs();
        if (!r2Smoke && (selected.isEmpty() || selected.contains("developer-api.spec.ts"))) {
            for (String device : List.of("desktop", "mobile")) {
                var account = new com.eypasoft.euframe.user.identity.adapter.in.web.dto.RegisterRequest();
                account.setUsername("developer_" + device);
                account.setEmail("developer-" + device + "@example.test");
                account.setPassword("FixturePassword1234");
                auth.register(account.toCommand());
            }
        }
        if (selected.contains("content-review-regression.spec.ts")) new ContentReviewBrowserFixture(auth, settings, jdbc);
        CommerceBrowserFixture commerce = !r2Smoke && (selected.isEmpty() || selected.contains("commerce-lifecycle.spec.ts"))
                ? new CommerceBrowserFixture(auth, wallets, jdbc) : null;
        AccountBrowserFixture accounts = !r2Smoke && (selected.isEmpty() || selected.contains("account-lifecycle.spec.ts"))
                ? new AccountBrowserFixture(auth, wallets, jdbc) : null;
        if (selected.contains("forum-governance.spec.ts")) seedForumAccounts(auth);
        if (!r2Smoke && (selected.isEmpty() || selected.contains("messaging-lifecycle.spec.ts"))) seedMessagingAccounts(auth);
        if (!r2Smoke && (selected.isEmpty() || selected.contains("admin-lifecycle.spec.ts"))) seedAdminAccounts(auth);
        if (!r2Smoke && (selected.isEmpty() || selected.contains("content-publication.spec.ts"))) {
            var reviewer = new com.eypasoft.euframe.user.identity.adapter.in.web.dto.RegisterRequest();
            reviewer.setUsername("content-reviewer");
            reviewer.setEmail("content-reviewer@example.test");
            reviewer.setPassword("FixturePassword1234");
            long reviewerId = auth.register(reviewer.toCommand()).id();
            jdbc.update("UPDATE identity.user_account SET role='EDITOR' WHERE id=?", reviewerId);
        }
        String browserPort = r2Smoke ? "3000" : "3198";
        boolean windows = System.getProperty("os.name").toLowerCase().contains("win");
        var command = new ArrayList<>(windows
                ? List.of("cmd.exe", "/d", "/c", "npm.cmd", "run", "test:e2e", "--", "--workers=1")
                : List.of("npm", "run", "test:e2e", "--", "--workers=1"));
        command.add("--retries=0");
        if (r2Smoke) command.add("tests/e2e/r2-publication.spec.ts");
        else if (!selected.isEmpty()) {
            selected.forEach(spec -> command.add("tests/e2e/" + spec));
        } else {
            // Only these suites consume this disposable backend's fixtures. Browser-only mocks run independently.
            for (String suite : List.of("account-lifecycle", "admin-lifecycle", "commerce-lifecycle", "content-authoring-identity",
                    "content-publication", "creator-media-export", "danmaku-lifecycle", "developer-api", "forum-authoring",
                    "identity-lifecycle", "list-detail-scroll", "messaging-lifecycle", "music-player", "presence", "search",
                    "security-boundaries", "session-media-regression")) {
                command.add("tests/e2e/" + suite + ".spec.ts");
            }
        }
        var builder = new ProcessBuilder(command).directory(frontend.toFile()).redirectErrorStream(true)
                .redirectOutput(frontend.resolve("target/live-browser.log").toFile());
        builder.environment().remove("EUFRAME_E2E_BASE_URL");
        builder.environment().put("CI", "1");
        builder.environment().put("PLAYWRIGHT_JSON_OUTPUT_FILE", frontend.resolve("target/live-browser-results.json").toString());
        builder.environment().put("EUFRAME_E2E_LIVE_BACKEND", "1");
        if (selected.contains("forum-governance.spec.ts")) builder.environment().put("EUFRAME_E2E_FORUM_REVIEW", "1");
        builder.environment().put("EUFRAME_E2E_PORT", browserPort);
        builder.environment().put("NUXT_API_PROXY_TARGET", "http://127.0.0.1:" + port);
        builder.environment().put("NUXT_PUBLIC_WS_BASE", "http://127.0.0.1:" + port);
        builder.environment().put("NUXT_PUBLIC_SITE_URL", "http://127.0.0.1:" + browserPort);
        if (r2Smoke) {
            Path probeImage = configureR2();
            Files.copy(probeImage, frontend.resolve("target/r2-browser-smoke.png"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            builder.environment().put("EUFRAME_E2E_R2_MEDIA_FILE", probeImage.toString());
            builder.environment().put("EUFRAME_E2E_R2_PUBLICATION", "1");
            builder.environment().keySet().removeIf(name -> name.startsWith("EUFRAME_R2_"));
        }
        boolean needsMail = !r2Smoke && (selected.isEmpty() || selected.contains("identity-lifecycle.spec.ts"));
        try (var mail = needsMail ? new MailBrowserFixture(settings) : null) {
            if (mail != null) mail.configure(builder);
            try {
                runBrowser(builder);
                if (accounts != null) accounts.verify();
                if (commerce != null) {
                    commerce.verify();
                    commerce.prepareSettlements(settlements, settings);
                    var financeCommand = new ArrayList<>(command);
                    financeCommand.removeIf(argument -> argument.startsWith("tests/e2e/"));
                    financeCommand.add("tests/e2e/finance-lifecycle.spec.ts");
                    builder.command(financeCommand).redirectOutput(frontend.resolve("target/live-finance-browser.log").toFile());
                    builder.environment().put("EUFRAME_E2E_FINANCE_PHASE", "1");
                    builder.environment().put("PLAYWRIGHT_JSON_OUTPUT_FILE", frontend.resolve("target/live-finance-results.json").toString());
                    runBrowser(builder);
                    commerce.verifyWithdrawals();
                }
                assertThat(jdbc.queryForObject("""
                    SELECT count(*) FROM content.lyrics_credit
                    WHERE lyrics_id=975401 AND credited_name='Fixture translator'
                    """, Integer.class)).isEqualTo(1);
            } finally {
                if (r2Smoke) cleanupR2(frontend);
            }
        }
    }

    /** A comma-separated selection shares one isolated backend and only provisions fixtures needed by those suites. */
    private static List<String> selectedBrowserSpecs() {
        String requested = System.getProperty("euframe.browser-spec");
        if (requested == null) return List.of();
        var suites = java.util.Arrays.stream(requested.split(",", -1)).map(String::strip).distinct().toList();
        for (String suite : suites) assertThat(suite).matches("[a-z0-9-]+\\.spec\\.ts");
        return suites;
    }

    private static void runBrowser(ProcessBuilder builder) throws Exception {
        var process = builder.start();
        try {
            long timeoutMinutes = selectedBrowserSpecs().size() == 1 ? 10 : 25;
            assertThat(process.waitFor(timeoutMinutes, java.util.concurrent.TimeUnit.MINUTES)).as("Browser suite timeout").isTrue();
            assertThat(process.exitValue()).as("Browser output: %s", builder.redirectOutput().file()).isZero();
            assertThat(Files.readString(builder.redirectOutput().file().toPath()))
                    .as("Server-side Nuxt context must survive authenticated navigation")
                    .doesNotContain("[NUXT_E1001]");
        } finally {
            if (process.isAlive()) {
                process.descendants().forEach(ProcessHandle::destroy);
                process.destroy();
                process.waitFor(10, java.util.concurrent.TimeUnit.SECONDS);
            }
        }
    }

    private void seedForumAccounts(com.eypasoft.euframe.user.identity.application.AuthService auth) {
        for (String device : List.of("desktop", "mobile")) {
            for (String role : List.of("author", "moderator", "admin")) {
                String name = "forum_" + role + "_" + device;
                var request = new com.eypasoft.euframe.user.identity.adapter.in.web.dto.RegisterRequest();
                request.setUsername(name);
                request.setNickname(name);
                request.setEmail(name + "@example.test");
                request.setPassword("FixturePassword1234");
                long id = auth.register(request.toCommand()).id();
                if (role.equals("admin")) jdbc.update("UPDATE identity.user_account SET role='ADMIN' WHERE id=?", id);
            }
        }
    }

    private void seedAdminAccounts(com.eypasoft.euframe.user.identity.application.AuthService auth) {
        for (String device : List.of("desktop", "mobile")) {
            for (String role : List.of("admin", "editor")) {
                String name = "review_" + role + "_" + device;
                var request = new com.eypasoft.euframe.user.identity.adapter.in.web.dto.RegisterRequest();
                request.setUsername(name);
                request.setEmail(name + "@example.test");
                request.setPassword("FixturePassword1234");
                long id = auth.register(request.toCommand()).id();
                jdbc.update("UPDATE identity.user_account SET role=? WHERE id=?",
                        role.toUpperCase(java.util.Locale.ROOT), id);
            }
            for (String name : List.of("规范标签 " + device, "别名标签 " + device)) {
                jdbc.update("INSERT INTO content.tag(name,normalized_name) VALUES(?,?)", name, name);
            }
        }
    }

    private void seedMessagingAccounts(com.eypasoft.euframe.user.identity.application.AuthService auth) {
        for (String device : List.of("desktop", "mobile")) {
            var ids = new ArrayList<Long>();
            for (String role : List.of("sender", "receiver", "outsider")) {
                String name = "chat_" + role + "_" + device;
                var request = new com.eypasoft.euframe.user.identity.adapter.in.web.dto.RegisterRequest();
                request.setUsername(name);
                request.setNickname(name);
                request.setEmail(name + "@example.test");
                request.setPassword("FixturePassword1234");
                ids.add(auth.register(request.toCommand()).id());
            }
            for (int i = 1; i <= 35; i++) {
                jdbc.update("""
                        INSERT INTO message.chat_message(sender_id,receiver_id,content,type,status,created_at)
                        VALUES (?, ?, ?, 1, 1, now() - interval '1 day')
                        """, ids.get(0), ids.get(1), "历史私信 " + i);
            }
        }
    }

    private Path configureR2() throws Exception {
        locations.save(new StorageLocationAdminService.SaveLocation(R2_LOCATION, "Disposable R2 browser fixture", "s3",
                true, true, "provider-presign", "", Map.of("endpoint", requiredEnvironment("EUFRAME_R2_ENDPOINT"),
                "region", "auto", "bucket", requiredEnvironment("EUFRAME_R2_BUCKET")),
                Map.of("accessKeyId", requiredEnvironment("EUFRAME_R2_ACCESS_KEY_ID"),
                        "secretAccessKey", requiredEnvironment("EUFRAME_R2_SECRET_ACCESS_KEY"))));
        jdbc.update("UPDATE identity.user_account SET role='ADMIN' WHERE id=975001");
        var image = new java.awt.image.BufferedImage(2048, 2048, java.awt.image.BufferedImage.TYPE_INT_RGB);
        var random = new java.util.Random(20261105);
        for (int row = 0; row < image.getHeight(); row++) {
            for (int column = 0; column < image.getWidth(); column++) image.setRGB(column, row, random.nextInt());
        }
        Path file = mediaRoot.resolve("r2-browser-smoke.png");
        assertThat(javax.imageio.ImageIO.write(image, "png", file.toFile())).isTrue();
        assertThat(Files.size(file)).isGreaterThan(10L * 1024 * 1024);
        return file;
    }

    private static String requiredEnvironment(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Missing explicit test setting: " + name);
        return value;
    }

    private void cleanupR2(Path frontend) throws Exception {
        var provider = providers.require(R2_LOCATION);
        var records = new ArrayList<Map<String, Object>>();
        var identifiers = jdbc.queryForList("SELECT session_id FROM content.media_upload_session "
                + "WHERE owner_id=975001 AND storage_location_code=?", UUID.class, R2_LOCATION);
        for (UUID identifier : identifiers) {
            var session = uploads.get(identifier, 975001);
            assertThat(session.storageKey()).startsWith("content/975001/").contains("/" + identifier + ".");
            try {
                if (session.providerUploadId() == null) {
                    provider.cleanupUninitializedUpload(new InitiateUploadCommand(session.storageKey(),
                            session.expectedSize(), session.expectedMimeType(), session.originalFilename()));
                } else {
                    provider.cleanupUpload(session.uploadContext(), null);
                }
                records.add(Map.of("sessionId", identifier.toString(), "key", session.storageKey(),
                        "bytes", session.expectedSize(), "parts", session.totalParts() == null ? 0 : session.totalParts(),
                        "cleaned", provider.headObject(StorageObjectRef.ofKey(session.storageKey())).isEmpty()));
            } catch (RuntimeException failure) {
                records.add(Map.of("sessionId", identifier.toString(), "key", session.storageKey(),
                        "cleaned", false, "errorType", failure.getClass().getSimpleName()));
            }
        }
        new com.fasterxml.jackson.databind.ObjectMapper().writerWithDefaultPrettyPrinter()
                .writeValue(frontend.resolve("target/r2-browser-cleanup.json").toFile(), records);
        assertThat(records).allSatisfy(record -> assertThat(record.get("cleaned")).isEqualTo(true));
    }

    private void seed() throws Exception {
        Path media = Files.createDirectories(mediaRoot.resolve("browser"));
        Files.write(media.resolve("cover.png"), java.util.Base64.getDecoder()
                .decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jp1sAAAAASUVORK5CYII="));
        // A real, tiny 30-second video exercises media state, not only an empty player shell.
        try (var video = new org.springframework.core.io.ClassPathResource("media/playback-fixture.mp4").getInputStream()) {
            Files.copy(video, media.resolve("probe.mp4"));
        }
        // PCM silence is generated in the test instead of relying on any external music server.
        var wav = java.nio.ByteBuffer.allocate(44 + 16000).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        wav.put("RIFF".getBytes(java.nio.charset.StandardCharsets.US_ASCII)).putInt(36 + 16000)
                .put("WAVEfmt ".getBytes(java.nio.charset.StandardCharsets.US_ASCII)).putInt(16).putShort((short) 1)
                .putShort((short) 1).putInt(8000).putInt(16000).putShort((short) 2).putShort((short) 16)
                .put("data".getBytes(java.nio.charset.StandardCharsets.US_ASCII)).putInt(16000);
        Files.write(media.resolve("probe.wav"), wav.array());
        locations.save(new StorageLocationAdminService.SaveLocation(BROWSER_MEDIA_LOCATION, "Browser fixture media", "local",
                true, true, "application-stream", "", Map.of("root", mediaRoot.toString()), Map.of()));
        long videoSize = Files.size(media.resolve("probe.mp4"));
        assertThat(providers.require(BROWSER_MEDIA_LOCATION).headObject(StorageObjectRef.ofKey("browser/probe.mp4")))
                .as("Playback fixture readable through its configured storage location")
                .hasValueSatisfying(stat -> assertThat(stat.byteSize()).isEqualTo(videoSize));
        jdbc.update("""
                INSERT INTO identity.user_account(id,username,nickname,password,role,status,created_at,updated_at,version,token_version)
                VALUES(975001,'browser-fixture','Browser fixture','x','USER',1,now(),now(),0,0)
                """);
        jdbc.update("UPDATE identity.user_account SET password=? WHERE id=975001",
                new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder().encode("FixturePassword1234"));
        jdbc.update("""
                INSERT INTO ledger.wallet_entry
                    (user_id,asset_type,amount,balance_before,balance_after,business_type,business_key,created_at)
                SELECT 975001,'BALANCE',1,n-1,n,'TEST','browser-focus-'||n,now()-make_interval(secs=>n)
                FROM generate_series(1,25) n
                """);
        jdbc.update("""
                INSERT INTO content.media_asset(id,owner_id,storage_location_code,bucket_name,storage_key,original_filename,
                                                media_kind,mime_type,byte_size,sha256,status)
                VALUES(975101,975001,?,'','browser/cover.png','cover.png','IMAGE','image/png',?,repeat('1',64),'READY'),
                      (975102,975001,?,'','browser/probe.mp4','probe.mp4','VIDEO','video/mp4',?,repeat('2',64),'READY'),
                      (975103,975001,?,'','browser/probe.wav','probe.wav','AUDIO','audio/wav',?,repeat('3',64),'READY')
                """, BROWSER_MEDIA_LOCATION, Files.size(media.resolve("cover.png")), BROWSER_MEDIA_LOCATION, videoSize,
                BROWSER_MEDIA_LOCATION, Files.size(media.resolve("probe.wav")));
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
                INSERT INTO content.video_episode(article_id,video_asset_id,poster_asset_id,title,position)
                SELECT id,975102,975101,'Episode',0 FROM content.article WHERE author_id=975001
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
        seedSearch();
        seedMediaLibraryAndBooks(media);
    }

    private void seedMediaLibraryAndBooks(Path media) throws Exception {
        jdbc.update("""
                INSERT INTO forum.topic(id,board_id,author_id,title,content_html,type,featured,published_at)
                SELECT 977501,id,975001,'关于创作中心媒体管理与小说阅读器格式的常见问题','<p>论坛标题标签排版检查。</p>',
                    'QUESTION',true,now() FROM forum.board ORDER BY id LIMIT 1
                """);
        for (int index = 1; index <= 2; index++) {
            String filename = "library-unused-" + index + ".png";
            Files.copy(media.resolve("cover.png"), media.resolve(filename));
            jdbc.update("""
                    INSERT INTO content.media_asset(id,owner_id,storage_location_code,bucket_name,storage_key,
                        original_filename,media_kind,mime_type,byte_size,status)
                    VALUES(?,975001,?,'',?,?,'IMAGE','image/png',?,'READY')
                    """, 975110 + index, BROWSER_MEDIA_LOCATION, "browser/" + filename, filename, Files.size(media.resolve(filename)));
        }
        jdbc.update("""
                INSERT INTO content.literature_chapter(id,article_id,position,title,body_html,word_count,published_at)
                VALUES(977301,977003,1,'第一章 晨光','<p>小马在晨光里醒来。</p><p>友谊的故事开始了。</p>',20,now()),
                      (977302,977003,2,'第二章 星空','<p>星光落在远方，新的旅程正在继续。</p>',18,now())
                """);
    }

    private void seedSearch() {
        jdbc.update("UPDATE content.media_asset SET width=480,height=640 WHERE id=975101");
        jdbc.update("""
                INSERT INTO content.article(id,author_id,article_type,status,visibility,title,summary,body_html,
                                            cover_asset_id,content_rating,published_at)
                VALUES(977001,975001,'GAME','PUBLISHED','PUBLIC',?,'搜索回归游戏简介','<p>搜索回归</p>',975101,'GENERAL',now()),
                      (977002,975001,'GALLERY','PUBLISHED','PUBLIC','搜索回归图集','搜索回归图集简介','',975101,'GENERAL',now()),
                      (977003,975001,'LITERATURE','PUBLISHED','PUBLIC','搜索回归文学','搜索回归文学简介','<p>正文</p>',975101,'GENERAL',now()),
                      (977004,975001,'MUSIC','PUBLISHED','PUBLIC','搜索回归音乐','搜索回归音乐简介','',975101,'GENERAL',now())
                """, "【推荐/Win/冒险】搜索回归 冬日归途 Open Pony（Second Life 外链）100%_ " + "长标题".repeat(30));
        jdbc.update("INSERT INTO content.article_stat(article_id,view_count,like_count) "
                + "SELECT id,42,7 FROM content.article WHERE id BETWEEN 977001 AND 977004");
        jdbc.update("INSERT INTO content.game_article(article_id,engine) VALUES(977001,'Unity')");
        jdbc.update("INSERT INTO content.gallery_article(article_id,layout_style) VALUES(977002,'GRID')");
        jdbc.update("INSERT INTO content.gallery_image(article_id,image_asset_id,position) VALUES(977002,975101,0)");
        jdbc.update("INSERT INTO content.literature_article(article_id,word_count,reading_minutes) VALUES(977003,4200,21)");
        jdbc.update("INSERT INTO content.music_article(article_id,album_title,album_artist) VALUES(977004,'回归专辑','回归歌手')");
        jdbc.update("""
                INSERT INTO content.music_track(article_id,audio_asset_id,cover_asset_id,title,artist,position,track_number,duration_ms)
                VALUES(977004,975103,975101,'回归曲目','回归歌手',0,1,185000)
                """);
    }

    /** External QQ token exchange is excluded; browser handoff, binding and session cookies use the real application. */
    private void seedSecurityFlows(com.eypasoft.euframe.user.identity.application.AuthService auth,
                                   com.eypasoft.euframe.system.service.SysConfigService settings,
                                   org.springframework.data.redis.core.StringRedisTemplate redis) {
        settings.saveConfig("oauth_config", "Browser QQ fixture", Map.of("qqEnabled", true, "qqAppId", "fixture-app",
                "qqAppKey", "fixture-secret", "qqRedirectUri", "http://127.0.0.1:3198/oauth/qq/callback"), null);
        for (String device : List.of("desktop", "mobile")) {
            var registration = new com.eypasoft.euframe.user.identity.adapter.in.web.dto.RegisterRequest();
            registration.setUsername("browser_qq_" + device);
            registration.setEmail("browser-qq-" + device + "@example.test");
            registration.setPassword("FixturePassword1234");
            auth.register(registration.toCommand());
            String ticket = (device.equals("desktop") ? "a" : "b").repeat(64);
            String state = (device.equals("desktop") ? "c" : "d").repeat(64);
            redis.opsForValue().set("oauth:qq:ticket:" + ticket, state + ":browser-qq-" + device, java.time.Duration.ofMinutes(30));
        }
        jdbc.update("UPDATE content.article SET body_html=? WHERE id=976060",
                "<span>".repeat(12_000) + "Nested browser text" + "</span>".repeat(12_000));
    }
}
