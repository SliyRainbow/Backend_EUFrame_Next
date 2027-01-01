package com.eypasoft.euframe;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class CollectionSettingsHttpIntegrationTest extends ApplicationHttpTestSupport {
    private static final String SETTINGS = "/api/v1/collections/default/settings";
    private final ObjectMapper json = JsonMapper.builder().build();

    @Test
    void settingsArePrivateByDefaultAndOnlyTheSignedInOwnerCanPublishTheirFavorites(@Autowired JdbcTemplate jdbc) throws Exception {
        var guest = HttpClient.newHttpClient();
        assertThat(request(guest, "GET", SETTINGS, null).statusCode()).isEqualTo(401);
        assertThat(request(guest, "PUT", SETTINGS, "{\"visibility\":\"PUBLIC\"}").statusCode()).isEqualTo(401);
        var cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        var owner = HttpClient.newBuilder().cookieHandler(cookies).build();
        var registered = request(owner, "POST", "/api/v1/auth/register",
                "{\"username\":\"collectionowner\",\"email\":\"collectionowner@example.test\",\"password\":\"Password1234\"}");
        assertThat(registered.statusCode()).as(registered.body()).isEqualTo(201);
        long ownerId = json.readTree(registered.body()).path("data").path("id").asLong();
        assertThat(request(owner, "POST", "/api/v1/auth/login",
                "{\"account\":\"collectionowner\",\"password\":\"Password1234\"}").statusCode()).isEqualTo(200);
        assertThat(visibility(owner)).isEqualTo("PRIVATE");
        long articleId = jdbc.queryForObject("""
                INSERT INTO content.article(author_id,article_type,status,visibility,title,body_html,content_rating,published_at)
                VALUES (?, 'LITERATURE','PUBLISHED','PUBLIC','Favorite HTTP test','','GENERAL',CURRENT_TIMESTAMP) RETURNING id
                """, Long.class, ownerId);
        jdbc.update("INSERT INTO content.literature_article(article_id) VALUES (?)", articleId);
        assertThat(request(owner, "PUT", "/api/v1/collections/default/articles/" + articleId, "{}").statusCode()).isEqualTo(200);
        String favorites = "/api/v1/collections/users/" + ownerId + "/articles";
        assertThat(total(guest, favorites)).isZero();
        assertThat(total(owner, favorites)).isEqualTo(1);
        assertThat(request(owner, "PUT", SETTINGS, "{}").statusCode()).isEqualTo(400);
        assertThat(request(owner, "PUT", SETTINGS, "{\"visibility\":\"FRIENDS\"}").statusCode()).isEqualTo(400);
        var published = request(owner, "PUT", SETTINGS, "{\"visibility\":\"PUBLIC\",\"ownerId\":99999999}");
        assertThat(published.statusCode()).as(published.body()).isEqualTo(200);
        assertThat(visibility(owner)).isEqualTo("PUBLIC");
        assertThat(total(guest, favorites)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM collection.user_collection WHERE owner_id=99999999", Long.class)).isZero();
        assertThat(request(owner, "PUT", SETTINGS, "{\"visibility\":\"PRIVATE\"}").statusCode()).isEqualTo(200);
        assertThat(total(guest, favorites)).isZero();
        assertThat(total(owner, favorites)).isEqualTo(1);
    }

    private String visibility(HttpClient client) throws Exception {
        var response = request(client, "GET", SETTINGS, null);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return json.readTree(response.body()).path("data").path("visibility").asText();
    }

    private int total(HttpClient client, String path) throws Exception {
        var response = request(client, "GET", path, null);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return json.readTree(response.body()).path("data").path("totalElements").asInt();
    }

    private HttpResponse<String> request(HttpClient client, String method, String path, String body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(15)).header("X-EUFrame-CSRF", "1").header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
