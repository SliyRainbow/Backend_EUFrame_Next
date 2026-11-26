package com.eypasoft.euframe;

import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.common.response.ApiBusinessCode;

import com.eypasoft.euframe.system.service.SysConfigService;
import com.eypasoft.euframe.user.identity.application.AuthService;
import com.eypasoft.euframe.user.identity.adapter.in.web.dto.RegisterRequest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** 通过真实 HTTP 验证作品、章节、公开评论与分区关闭使用一致的读者权限。 */
class ContentAccessHttpIntegrationTest extends ApplicationHttpTestSupport {
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void maintenanceNoticeFollowsTheRequestLanguage(@Autowired SysConfigService settings) throws Exception {
        String notice = "凌晨两点数据库升级";
        var messages = Map.of("zh-CN", notice, "en-US", "The site is currently under maintenance. Please try again later");
        var endpoint = URI.create("http://127.0.0.1:" + port + "/api/content/feed");
        settings.saveConfig("announcement", null, Map.of("maintenanceMode", true, "maintenanceNotice", notice), null);
        try (var client = HttpClient.newHttpClient()) {
            for (var entry : messages.entrySet()) {
                var request = HttpRequest.newBuilder(endpoint).header(HttpHeaders.ACCEPT_LANGUAGE, entry.getKey())
                        .timeout(Duration.ofSeconds(15)).GET().build();
                var response = client.send(request, HttpResponse.BodyHandlers.ofString());
                assertThat(response.statusCode()).isEqualTo(503);
                assertThat(response.headers().firstValue(HttpHeaders.RETRY_AFTER)).contains("60");
                assertThat(response.headers().allValues(HttpHeaders.VARY)).contains(HttpHeaders.ACCEPT_LANGUAGE);
                var body = json.readTree(response.body());
                assertThat(body.path("code").asInt()).isEqualTo(ApiBusinessCode.MAINTENANCE_MODE);
                assertThat(body.path("messageKey").asText()).isEqualTo("system.maintenance_mode");
                assertThat(body.path("message").asText()).as(entry.getKey()).isEqualTo(entry.getValue());
            }
        } finally {
            settings.saveConfig("announcement", null, Map.of("maintenanceMode", false, "maintenanceNotice", ""), null);
        }
    }

    @Test
    void readersCannotBypassRatingMembershipOrDisabledChannelsThroughSecondaryEndpoints(
            @Autowired AuthService auth, @Autowired JdbcTemplate jdbc, @Autowired SysConfigService settings,
            @Autowired com.eypasoft.euframe.content.application.port.out.MediaAssetAccessReader media) throws Exception {
        long author = account(auth, "policy_author");
        long reader = account(auth, "policy_reader");
        long editor = account(auth, "policy_editor");
        jdbc.update("UPDATE identity.user_account SET role='EDITOR' WHERE id=?", editor);
        HttpClient guest = HttpClient.newHttpClient();
        HttpClient member = login("policy_reader");
        HttpClient moderator = login("policy_editor");
        long general = article(jdbc, author, "PUBLIC", "GENERAL");
        long adult = article(jdbc, author, "PUBLIC", "ADULT");
        long unlisted = article(jdbc, author, "UNLISTED", "GENERAL");
        long members = article(jdbc, author, "MEMBERS_ONLY", "GENERAL");
        long asset = jdbc.queryForObject("""
                INSERT INTO content.media_asset(owner_id,storage_location_code,bucket_name,storage_key,media_kind,
                    mime_type,byte_size,sha256,status)
                VALUES(?,'local','','access-policy.png','IMAGE','image/png',10,repeat('a',64),'READY') RETURNING id
                """, Long.class, author);
        jdbc.update("UPDATE content.article SET cover_asset_id=? WHERE id=?", asset, members);
        for (long id : new long[]{general, adult, unlisted}) {
            jdbc.update("INSERT INTO interaction.comment(article_id,user_id,content_text,status) VALUES(?,?,'Review comment','VISIBLE')", id, reader);
        }
        String publicComments = "/api/interaction/users/" + reader + "/comments";
        var visible = body(get(guest, publicComments)).path("data");
        assertThat(visible.path("totalElements").asInt()).isEqualTo(1);
        assertThat(visible.path("content").get(0).path("articleId").asLong()).isEqualTo(general);
        assertThat(body(get(moderator, publicComments)).path("data").path("totalElements").asInt()).isEqualTo(2);
        assertThat(get(guest, "/api/content/articles/" + adult).statusCode()).isEqualTo(403);
        assertThat(get(guest, "/api/interaction/articles/" + adult + "/comments").statusCode()).isEqualTo(404);
        assertThat(get(guest, "/api/content/articles/" + members).statusCode()).isEqualTo(401);
        assertThat(get(member, "/api/content/articles/" + members).statusCode()).isEqualTo(200);
        long chapter = jdbc.queryForObject("SELECT id FROM content.literature_chapter WHERE article_id=?", Long.class, members);
        String chapterPath = "/api/content/articles/" + members + "/chapters/" + chapter;
        assertThat(get(guest, chapterPath).statusCode()).isEqualTo(401);
        assertThat(get(member, chapterPath).statusCode()).isEqualTo(200);
        assertThat(media.isReadableBy(asset, ContentRating.MATURE, null)).isFalse();
        assertThat(media.isReadableBy(asset, ContentRating.MATURE, reader)).isTrue();

        assertThat(get(guest, "/api/recommendations?type=LITERATURE").statusCode()).isEqualTo(200);
        settings.saveConfig("feature_modules", null, Map.of("literature", false), null);
        assertThat(media.isReadableBy(asset, ContentRating.MATURE, reader)).isFalse();
        assertThat(get(member, chapterPath).statusCode()).isEqualTo(403);
        assertThat(get(moderator, chapterPath).statusCode()).isEqualTo(200);
        assertThat(get(guest, "/api/content/articles/" + general).statusCode()).isEqualTo(403);
        assertThat(body(get(guest, publicComments)).path("data").path("totalElements").asInt()).isZero();
        assertThat(get(guest, "/api/recommendations?type=LITERATURE").statusCode()).isEqualTo(403);
        assertThat(body(get(guest, "/api/search/result?keyword=Access&type=ALL")).path("data").path("totalElements").asInt()).isZero();
    }

    private long account(AuthService auth, String name) {
        RegisterRequest request = new RegisterRequest();
        request.setUsername(name);
        request.setEmail(name + "@example.test");
        request.setPassword("FixturePassword1234");
        return auth.register(request.toCommand()).id();
    }

    private long article(JdbcTemplate jdbc, long author, String visibility, String rating) {
        long id = jdbc.queryForObject("""
                INSERT INTO content.article(author_id,article_type,status,visibility,content_rating,title,body_html,published_at)
                VALUES(?,'LITERATURE','PUBLISHED',?,?,'Access fixture','<p>Introduction</p>',now()) RETURNING id
                """, Long.class, author, visibility, rating);
        jdbc.update("INSERT INTO content.literature_article(article_id) VALUES(?)", id);
        jdbc.update("""
                INSERT INTO content.literature_chapter(article_id,position,title,body_html,published_at)
                VALUES(?,0,'Chapter','<p>Chapter body</p>',now())
                """, id);
        return id;
    }

    private HttpClient login(String account) throws Exception {
        var client = HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/auth/login"))
                .header("Content-Type", "application/json").header("X-EUFrame-CSRF", "1")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of("account", account, "password", "FixturePassword1234"))))
                .build();
        var response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return client;
    }

    private HttpResponse<String> get(HttpClient client, String path) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(15)).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode body(HttpResponse<String> response) throws Exception {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return json.readTree(response.body());
    }
}
