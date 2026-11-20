package com.eypasoft.euframe;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.util.Map;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 使用真实事务、HTTP 鉴权与媒体引用验证商品图文从草稿到发布的可见性。 */
class ProductDescriptionHttpIntegrationTest extends ApplicationHttpTestSupport {
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void richDescriptionRoundtripsWithOwnershipPublicationAndDeletionProtection(@Autowired JdbcTemplate jdbc) throws Exception {
        var owner = HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
        var guest = HttpClient.newHttpClient();
        var registered = request(owner, "POST", "/api/auth/register", Map.of(
                "username", "productwriter", "email", "productwriter@example.test", "password", "Password1234"));
        assertThat(registered.statusCode()).as(registered.body()).isEqualTo(200);
        long ownerId = data(registered).path("id").asLong();
        assertThat(request(owner, "POST", "/api/auth/login", Map.of("account", "productwriter", "password", "Password1234")).statusCode()).isEqualTo(200);
        long merchantId = jdbc.queryForObject("INSERT INTO commerce.merchant(owner_user_id, display_name) VALUES (?, '图文测试店') RETURNING id",
                Long.class, ownerId);
        long asset = asset(jdbc, ownerId, "body-one.png");
        long unused = asset(jdbc, ownerId, "body-unused.png");
        String image = "/api/content/media-assets/" + asset + "/content";
        String literal = "/api/content/media-assets/" + unused + "/content";
        assertThat(request(guest, "GET", "/api/content/media-assets/" + asset + "/access-url", null).statusCode()).isEqualTo(404);
        String html = "<h2>图文介绍</h2><p onclick=\"bad()\">正文</p><img src=\"" + image + "\"><p>" + literal + "</p>";
        var created = request(owner, "POST", "/api/commerce/merchant/products", listing(html));
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        long id = data(created).path("id").asLong();
        assertThat(data(created).has("descriptionFormat")).isFalse();
        assertThat(data(created).path("description").asText()).contains(image).doesNotContain("onclick");
        assertThat(jdbc.queryForList("SELECT asset_id FROM commerce.product_description_image WHERE product_id=?", Long.class, id)).containsExactly(asset);
        assertThat(request(guest, "GET", "/api/content/media-assets/" + asset + "/access-url", null).statusCode()).isEqualTo(404);
        jdbc.update("UPDATE commerce.product SET status='LISTED', listed_at=CURRENT_TIMESTAMP WHERE id=?", id);
        assertThat(request(guest, "GET", "/api/content/media-assets/" + asset + "/access-url", null).statusCode()).isEqualTo(200);
        assertThat(request(guest, "GET", "/api/content/media-assets/" + unused + "/access-url", null).statusCode()).isEqualTo(404);
        var detail = data(request(guest, "GET", "/api/commerce/storefront/products/" + id, null));
        assertThat(detail.path("description").asText()).contains("<h2>图文介绍</h2>");
        assertThat(detail.path("imageUrls").size()).isZero();
        var list = data(request(guest, "GET", "/api/commerce/storefront/products?merchantId=" + merchantId, null));
        assertThat(list.path("content").get(0).path("description").isNull()).isTrue();
        assertThat(request(owner, "DELETE", "/api/content/media-assets/" + asset, null).statusCode()).isEqualTo(409);
        jdbc.update("UPDATE commerce.merchant SET status='SUSPENDED' WHERE id=?", merchantId);
        assertThat(request(guest, "GET", "/api/content/media-assets/" + asset + "/access-url", null).statusCode()).isEqualTo(404);
        jdbc.update("UPDATE commerce.merchant SET status='ACTIVE' WHERE id=?", merchantId);
        jdbc.update("UPDATE commerce.product SET status='DRAFT' WHERE id=?", id);
        assertThat(request(owner, "PUT", "/api/commerce/merchant/products/" + id, listing("<p>移除插图</p>")).statusCode()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM commerce.product_description_image WHERE product_id=?", Long.class, id)).isZero();
        assertThat(request(owner, "DELETE", "/api/content/media-assets/" + asset, null).statusCode()).isEqualTo(200);
    }

    private Map<String, Object> listing(String html) {
        return Map.of("title", "图文商品", "description", html, "imageUrls", List.of(), "attributes", List.of());
    }

    private long asset(JdbcTemplate jdbc, long ownerId, String key) {
        return jdbc.queryForObject("""
                INSERT INTO content.media_asset(owner_id,storage_location_code,bucket_name,storage_key,
                    original_filename,media_kind,mime_type,byte_size,status)
                VALUES (?, 'local', '', ?, ?, 'IMAGE', 'image/png', 128, 'READY') RETURNING id
                """, Long.class, ownerId, key, key);
    }

    private JsonNode data(HttpResponse<String> response) throws Exception { return json.readTree(response.body()).path("data"); }

    private HttpResponse<String> request(HttpClient client, String method, String path, Object body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(15))
                .header("X-EUFrame-CSRF", "1").header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
