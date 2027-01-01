package com.eypasoft.euframe;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import com.eypasoft.euframe.user.identity.application.AuthService;
import com.eypasoft.euframe.user.identity.adapter.in.web.dto.RegisterRequest;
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

class UserPrivacyHttpIntegrationTest extends ApplicationHttpTestSupport {
    private final ObjectMapper json = JsonMapper.builder().build();
    private static final String SETTINGS = "/api/v1/me/privacy";

    @Test
    void privacyControlsBothApiListsAndPublicBirthdayWithoutDisclosingTheYear(@Autowired JdbcTemplate jdbc, @Autowired AuthService auth) throws Exception {
        var guest = HttpClient.newHttpClient();
        assertThat(request(guest, "GET", SETTINGS, null).statusCode()).isEqualTo(401);
        assertThat(request(guest, "PATCH", SETTINGS, "{\"birthdayPublic\":true}").statusCode()).isEqualTo(401);
        var owner = client();
        long ownerId = register(owner, "privacyowner", auth);
        var visitor = client();
        long visitorId = register(visitor, "privacyvisitor", auth);
        jdbc.update("UPDATE identity.user_account SET birthday='2000-02-29', privacy='FRIENDS', gender='FEMALE', race='UNICORN' WHERE id=?", ownerId);
        jdbc.update("INSERT INTO identity.user_follow(follower_id,following_id) VALUES (?,?),(?,?)", ownerId, visitorId, visitorId, ownerId);
        var initial = data(request(owner, "GET", SETTINGS, null));
        assertThat(initial.path("birthdayPublic").asBoolean()).isFalse();
        assertThat(initial.path("profileVisibility").asText()).isEqualTo("FRIENDS");
        assertThat(profile(guest, ownerId).path("birthday").asText("")).isEmpty();
        assertThat(profile(guest, ownerId).path("birthdayMonthDay").asText("")).isEmpty();
        assertThat(profile(visitor, ownerId).path("race").asText()).isEqualTo("UNICORN");
        assertThat(profile(guest, ownerId).path("race").asText("")).isEmpty();
        var updated = request(owner, "PATCH", SETTINGS,
                "{\"followingListPublic\":false,\"followerListPublic\":false,\"birthdayPublic\":true,\"ownerId\":" + visitorId + "}");
        assertThat(updated.statusCode()).as(updated.body()).isEqualTo(200);
        var publicProfile = profile(guest, ownerId);
        assertThat(publicProfile.path("followingListVisible").asBoolean()).isFalse();
        assertThat(publicProfile.path("followerListVisible").asBoolean()).isFalse();
        assertThat(publicProfile.path("followingCount").asInt()).isEqualTo(1);
        assertThat(publicProfile.path("followerCount").asInt()).isEqualTo(1);
        assertThat(publicProfile.path("birthday").asText("")).isEmpty();
        assertThat(publicProfile.path("birthdayMonthDay").asText()).isEqualTo("02-29");
        for (var list : new String[]{"following", "followers"}) {
            String path = "/api/v1/users/" + ownerId + "/" + list;
            assertThat(request(guest, "GET", path, null).statusCode()).isEqualTo(403);
            assertThat(request(visitor, "GET", path, null).statusCode()).isEqualTo(403);
            assertThat(data(request(owner, "GET", path, null)).path("totalElements").asInt()).isEqualTo(1);
        }
        assertThat(data(request(visitor, "GET", SETTINGS, null)).path("followingListPublic").asBoolean()).isTrue();
        assertThat(request(owner, "PATCH", SETTINGS, "{}").statusCode()).isEqualTo(400);
        assertThat(request(owner, "PATCH", SETTINGS, "{\"profileVisibility\":\"ALL\"}").statusCode()).isEqualTo(400);
        data(request(owner, "PATCH", SETTINGS, "{\"followingListPublic\":true}"));
        assertThat(request(guest, "GET", "/api/v1/users/" + ownerId + "/following", null).statusCode()).isEqualTo(200);
        assertThat(request(guest, "GET", "/api/v1/users/" + ownerId + "/followers", null).statusCode()).isEqualTo(403);
        data(request(owner, "PATCH", SETTINGS, "{\"birthdayPublic\":false,\"profileVisibility\":\"PRIVATE\"}"));
        assertThat(profile(guest, ownerId).path("birthdayMonthDay").asText("")).isEmpty();
        assertThat(profile(visitor, ownerId).path("race").asText("")).isEmpty();
        assertThat(data(request(owner, "GET", "/api/v1/me/profile", null)).path("birthday").asText()).isEqualTo("2000-02-29");
    }

    private HttpClient client() { return HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build(); }

    private long register(HttpClient client, String username, AuthService auth) throws Exception {
        var registration = new RegisterRequest();
        registration.setUsername(username);
        registration.setEmail(username + "@example.test");
        registration.setPassword("Password1234");
        long id = auth.register(registration.toCommand()).id();
        data(request(client, "POST", "/api/v1/auth/login", json.writeValueAsString(java.util.Map.of("account", username, "password", "Password1234"))));
        return id;
    }

    private JsonNode profile(HttpClient client, long id) throws Exception { return data(request(client, "GET", "/api/v1/users/" + id, null)); }

    private JsonNode data(HttpResponse<String> response) throws Exception {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return json.readTree(response.body()).path("data");
    }

    private HttpResponse<String> request(HttpClient client, String method, String path, String body) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(15))
                .header("X-EUFrame-CSRF", "1").header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
    }
}
