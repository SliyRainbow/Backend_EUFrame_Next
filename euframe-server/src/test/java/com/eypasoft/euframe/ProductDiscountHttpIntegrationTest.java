package com.eypasoft.euframe;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import com.eypasoft.euframe.user.identity.adapter.in.web.dto.RegisterRequest;
import com.eypasoft.euframe.user.identity.application.AuthService;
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
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** 验证长期活动从商户设置到店面、购物车与结算报价使用同一套规则。 */
class ProductDiscountHttpIntegrationTest extends ApplicationHttpTestSupport {
    private final ObjectMapper json = JsonMapper.builder().build();

    @Test
    void ongoingPromotionIsScopedAuthorizedAndConsistentAcrossBuyerViews(@Autowired JdbcTemplate jdbc, @Autowired AuthService auth) throws Exception {
        var owner = account("discountowner", auth);
        var buyer = account("discountbuyer", auth);
        var outsider = account("discountoutsider", auth);
        long merchant = merchant(jdbc, owner.id());
        merchant(jdbc, outsider.id());
        long product = product(jdbc, merchant, "长期活动商品");
        long other = product(jdbc, merchant, "普通商品");
        long sku = sku(jdbc, product, 998);
        sku(jdbc, product, 3000);
        long otherSku = sku(jdbc, other, 1000);
        String path = "/api/v1/commerce/merchant/products/" + product + "/discount";
        String startsAt = Instant.now().minus(Duration.ofDays(366)).truncatedTo(ChronoUnit.SECONDS).toString();
        var promotion = Map.of("name", "消费立减", "rate", "0.50", "startsAt", startsAt);

        assertThat(request(HttpClient.newHttpClient(), "PUT", path, promotion).statusCode()).isEqualTo(401);
        assertThat(request(outsider.client(), "PUT", path, promotion).statusCode()).isEqualTo(404);
        assertThat(request(outsider.client(), "GET", path, null).statusCode()).isEqualTo(404);
        JsonNode saved = data(request(owner.client(), "PUT", path, promotion));
        assertThat(saved.path("name").asText()).isEqualTo("消费立减");
        assertThat(saved.path("endsAt").isNull()).isTrue();
        assertThat(data(request(owner.client(), "GET", path, null))).isEqualTo(saved);

        var guest = HttpClient.newHttpClient();
        JsonNode detail = data(request(guest, "GET", "/api/v1/commerce/storefront/products/" + product, null));
        assertThat(detail.path("productDiscount").path("name").asText()).isEqualTo("消费立减");
        assertThat(detail.path("productDiscount").path("endsAt").isNull()).isTrue();
        assertThat(detail.has("flashSale")).isFalse();
        assertThat(detail.path("minPricePoints").asLong()).isEqualTo(499L);
        assertThat(detail.path("originalPoints").asLong()).isEqualTo(998L);
        var promoted = data(request(guest, "GET", "/api/v1/commerce/storefront/discovery", null)).path("promotions");
        assertThat(promoted).hasSize(1);
        assertThat(promoted.get(0).path("id").asLong()).isEqualTo(product);
        assertThat(promoted.get(0).path("originalPoints").asLong()).isEqualTo(998L);
        assertThat(promoted.get(0).path("skus")).isEmpty();
        var discovery = data(request(guest, "GET", "/api/v1/commerce/storefront/discovery", null));
        assertThat(discovery.path("arrivals")).hasSize(2);
        assertThat(discovery.path("promotions")).hasSize(1);
        assertThat(discovery.path("promotions").get(0).path("minPricePoints").asLong()).isEqualTo(499L);
        assertThat(discovery.path("arrivals").get(0).path("skus")).isEmpty();
        assertThat(discovery.path("arrivals").get(0).path("description").isNull()).isTrue();
        assertThat(detail.path("skus")).extracting(row -> row.path("pricePoints").asLong()).containsExactly(499L, 1500L);
        assertThat(detail.path("skus")).extracting(row -> row.path("regularPricePoints").asLong()).containsExactly(998L, 3000L);
        JsonNode ordinary = data(request(guest, "GET", "/api/v1/commerce/storefront/products/" + other, null));
        assertThat(ordinary.path("productDiscount").isNull()).isTrue();
        assertThat(ordinary.path("minPricePoints").asLong()).isEqualTo(1000L);
        JsonNode cart = data(request(buyer.client(), "POST", "/api/v1/commerce/cart/items", Map.of("skuId", sku, "quantity", 2)));
        assertThat(cart.path("pricePoints").asLong()).isEqualTo(499L);
        var selection = Map.of("items", List.of(Map.of("skuId", sku, "quantity", 2), Map.of("skuId", otherSku, "quantity", 1)));
        JsonNode quote = data(request(buyer.client(), "POST", "/api/v1/commerce/orders/quote", selection)).get(0);
        assertThat(quote.path("totalPoints").asLong()).isEqualTo(1998L);
        assertThat(jdbc.queryForObject("SELECT price_points FROM commerce.product_sku WHERE id=?", Long.class, sku)).isEqualTo(998L);

        assertThat(request(outsider.client(), "DELETE", path, null).statusCode()).isEqualTo(404);
        var cancelled = request(owner.client(), "DELETE", path, null);
        assertThat(cancelled.statusCode()).isEqualTo(204);
        assertThat(cancelled.body()).isEmpty();
        assertThat(data(request(guest, "GET", "/api/v1/commerce/storefront/discovery", null)).path("promotions")).isEmpty();
        assertThat(data(request(buyer.client(), "GET", "/api/v1/commerce/cart", null)).get(0).path("pricePoints").asLong()).isEqualTo(998L);
        var regularQuote = data(request(buyer.client(), "POST", "/api/v1/commerce/orders/quote", selection)).get(0);
        assertThat(regularQuote.path("totalPoints").asLong()).isEqualTo(2996L);
    }

    private Account account(String username, AuthService auth) throws Exception {
        var client = HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
        // 准备账号不消耗共享测试环境的注册 IP 配额；登录与商城权限仍经真实 HTTP 验证。
        var registration = new RegisterRequest();
        registration.setUsername(username);
        registration.setEmail(username + "@example.test");
        registration.setPassword("Password1234");
        long id = auth.register(registration.toCommand()).id();
        data(request(client, "POST", "/api/v1/auth/login", Map.of("account", username, "password", "Password1234")));
        return new Account(client, id);
    }

    private long merchant(JdbcTemplate jdbc, long owner) {
        return jdbc.queryForObject("INSERT INTO commerce.merchant(owner_user_id,display_name) VALUES (?, '活动测试店') RETURNING id",
                Long.class, owner);
    }

    private long product(JdbcTemplate jdbc, long merchant, String title) {
        return jdbc.queryForObject("INSERT INTO commerce.product(merchant_id,title,status,listed_at) VALUES (?,?,'LISTED',now()) RETURNING id",
                Long.class, merchant, title);
    }

    private long sku(JdbcTemplate jdbc, long product, long points) {
        return jdbc.queryForObject("""
                INSERT INTO commerce.product_sku(product_id,display_name,price_points,stock_quantity)
                VALUES (?,'规格',?,100) RETURNING id
                """, Long.class, product, points);
    }

    private JsonNode data(HttpResponse<String> response) throws Exception {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return json.readTree(response.body()).path("data");
    }

    private HttpResponse<String> request(HttpClient client, String method, String path, Object body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(15))
                .header("X-EUFrame-CSRF", "1").header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private record Account(HttpClient client, long id) { }
}
