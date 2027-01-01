package com.eypasoft.euframe;

import tools.jackson.databind.JsonNode;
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
import java.util.Map;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 使用真实事务、HTTP 鉴权与媒体引用验证商品图文从草稿到发布的可见性。 */
class ProductDescriptionHttpIntegrationTest extends ApplicationHttpTestSupport {
    private final ObjectMapper json = JsonMapper.builder().build();

    @Test
    void richDescriptionRoundtripsWithOwnershipPublicationAndDeletionProtection(@Autowired JdbcTemplate jdbc) throws Exception {
        var owner = HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
        var guest = HttpClient.newHttpClient();
        var registered = request(owner, "POST", "/api/v1/auth/register", Map.of(
                "username", "productwriter", "email", "productwriter@example.test", "password", "Password1234"));
        assertThat(registered.statusCode()).as(registered.body()).isEqualTo(201);
        long ownerId = data(registered).path("id").asLong();
        assertThat(request(owner, "POST", "/api/v1/auth/login", Map.of("account", "productwriter", "password", "Password1234")).statusCode()).isEqualTo(200);
        long merchantId = jdbc.queryForObject("INSERT INTO commerce.merchant(owner_user_id, display_name) VALUES (?, '图文测试店') RETURNING id",
                Long.class, ownerId);
        long asset = asset(jdbc, ownerId, "body-one.png");
        long unused = asset(jdbc, ownerId, "body-unused.png");
        String image = "/api/v1/media/" + asset + "/content";
        String literal = "/api/v1/media/" + unused + "/content";
        assertThat(request(guest, "POST", "/api/v1/media/" + asset + "/grants",
                Map.of("purpose", "PREVIEW")).statusCode()).isEqualTo(404);
        String html = "<h2>图文介绍</h2><p onclick=\"bad()\">正文</p><img src=\"" + image + "\"><p>" + literal + "</p>";
        var created = request(owner, "POST", "/api/v1/commerce/merchant/products", listing(html));
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        long id = data(created).path("id").asLong();
        assertThat(data(created).has("descriptionFormat")).isFalse();
        assertThat(data(created).path("description").asText()).contains(image).doesNotContain("onclick");
        assertThat(jdbc.queryForList("SELECT asset_id FROM commerce.product_description_image WHERE product_id=?", Long.class, id)).containsExactly(asset);
        assertThat(request(guest, "POST", "/api/v1/media/" + asset + "/grants",
                Map.of("purpose", "PREVIEW")).statusCode()).isEqualTo(404);
        jdbc.update("UPDATE commerce.product SET status='LISTED', listed_at=CURRENT_TIMESTAMP WHERE id=?", id);
        assertThat(request(guest, "POST", "/api/v1/media/" + asset + "/grants",
                Map.of("purpose", "PREVIEW")).statusCode()).isEqualTo(200);
        assertThat(request(guest, "POST", "/api/v1/media/" + unused + "/grants",
                Map.of("purpose", "PREVIEW")).statusCode()).isEqualTo(404);
        var detail = data(request(guest, "GET", "/api/v1/commerce/storefront/products/" + id, null));
        assertThat(detail.path("description").asText()).contains("<h2>图文介绍</h2>");
        assertThat(detail.path("imageUrls").size()).isZero();
        var list = data(request(guest, "GET", "/api/v1/commerce/storefront/products?merchantId=" + merchantId, null));
        assertThat(list.path("content").get(0).path("description").isNull()).isTrue();
        assertThat(request(owner, "DELETE", "/api/v1/media/" + asset, null).statusCode()).isEqualTo(409);
        jdbc.update("UPDATE commerce.merchant SET status='SUSPENDED' WHERE id=?", merchantId);
        assertThat(request(guest, "POST", "/api/v1/media/" + asset + "/grants",
                Map.of("purpose", "PREVIEW")).statusCode()).isEqualTo(404);
        jdbc.update("UPDATE commerce.merchant SET status='ACTIVE' WHERE id=?", merchantId);
        jdbc.update("UPDATE commerce.product SET status='DRAFT' WHERE id=?", id);
        assertThat(request(owner, "PUT", "/api/v1/commerce/merchant/products/" + id, listing("<p>移除插图</p>")).statusCode()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM commerce.product_description_image WHERE product_id=?", Long.class, id)).isZero();
        assertThat(request(owner, "DELETE", "/api/v1/media/" + asset, null).statusCode()).isEqualTo(204);
    }

    @Test
    void workspaceGallerySkuMediaOrderSnapshotAndProductDeletionRoundtrip(@Autowired JdbcTemplate jdbc) throws Exception {
        var seller = HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
        var buyer = HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
        var guest = HttpClient.newHttpClient();

        assertThat(request(seller, "POST", "/api/v1/auth/register", Map.of(
                "username", "shopseller2", "email", "shopseller2@example.test", "password", "Password1234")).statusCode()).isEqualTo(201);
        assertThat(request(seller, "POST", "/api/v1/auth/login", Map.of("account", "shopseller2", "password", "Password1234")).statusCode()).isEqualTo(200);
        long sellerId = jdbc.queryForObject("SELECT id FROM identity.user_account WHERE username='shopseller2'", Long.class);
        jdbc.update("INSERT INTO commerce.merchant(owner_user_id, display_name) VALUES (?, '周边工坊')", sellerId);

        assertThat(request(buyer, "POST", "/api/v1/auth/register", Map.of(
                "username", "shopbuyer2", "email", "shopbuyer2@example.test", "password", "Password1234")).statusCode()).isEqualTo(201);
        assertThat(request(buyer, "POST", "/api/v1/auth/login", Map.of("account", "shopbuyer2", "password", "Password1234")).statusCode()).isEqualTo(200);
        long buyerId = jdbc.queryForObject("SELECT id FROM identity.user_account WHERE username='shopbuyer2'", Long.class);
        jdbc.update("""
                INSERT INTO commerce.shipping_address(user_id, receiver_name, receiver_phone, province, city, district, detail, is_default)
                VALUES (?, '买买君', '13800138000', '上海市', '上海市', '徐汇区', '漕溪北路 88 号', true)
                """, buyerId);
        jdbc.update("UPDATE ledger.user_wallet SET points = 10000 WHERE user_id = ?", buyerId);

        long mainAsset = asset(jdbc, sellerId, "gallery-main.png");
        long skuAsset = asset(jdbc, sellerId, "sku-variant.png");
        long otherOwnerAsset = asset(jdbc, buyerId, "other-owner.png");
        String mainUrl = "/api/v1/media/" + mainAsset + "/content";
        String skuUrl = "/api/v1/media/" + skuAsset + "/content";
        String otherUrl = "/api/v1/media/" + otherOwnerAsset + "/content";

        // 禁止引用他人账号名下的媒体资产
        var forbidden = request(seller, "POST", "/api/v1/commerce/merchant/products/workspace", Map.of(
                "title", "越权测试商品",
                "imageUrls", List.of(otherUrl),
                "attributes", List.of(),
                "skus", List.of(Map.of("displayName", "默认规格", "pricePoints", 100, "stockQuantity", 10, "active", true)),
                "submit", false));
        assertThat(forbidden.statusCode()).isEqualTo(403);

        // 一体化新建商品草稿并同步媒体库主图与规格图
        var created = request(seller, "POST", "/api/v1/commerce/merchant/products/workspace", Map.of(
                "title", "限定流沙立牌",
                "subtitle", "双面覆膜工艺",
                "imageUrls", List.of(mainUrl),
                "attributes", List.of(Map.of("name", "材质", "value", "高透亚克力")),
                "skus", List.of(Map.of(
                        "displayName", "星夜特别款",
                        "skuCode", "STAND-01",
                        "pricePoints", 200,
                        "stockQuantity", 5,
                        "imageUrl", skuUrl,
                        "active", true)),
                "submit", false));
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        long productId = data(created).path("id").asLong();
        long skuId = data(created).path("skus").get(0).path("id").asLong();
        assertThat(data(created).path("coverUrl").asText()).isEqualTo(mainUrl);
        assertThat(jdbc.queryForList("SELECT asset_id FROM commerce.product_media_asset WHERE product_id=? ORDER BY asset_id", Long.class, productId))
                .containsExactly(mainAsset, skuAsset);

        // 草稿态访客不可读取非公开作品库图片；在售态访客可正常读取
        assertThat(request(guest, "POST", "/api/v1/media/" + mainAsset + "/grants",
                Map.of("purpose", "PREVIEW")).statusCode()).isEqualTo(404);
        jdbc.update("UPDATE commerce.product SET status='LISTED', listed_at=CURRENT_TIMESTAMP WHERE id=?", productId);
        assertThat(request(guest, "POST", "/api/v1/media/" + mainAsset + "/grants",
                Map.of("purpose", "PREVIEW")).statusCode()).isEqualTo(200);
        assertThat(request(guest, "POST", "/api/v1/media/" + skuAsset + "/grants",
                Map.of("purpose", "PREVIEW")).statusCode()).isEqualTo(200);

        // 在售商品不允许直接删除
        assertThat(request(seller, "DELETE", "/api/v1/commerce/merchant/products/" + productId, null).statusCode()).isEqualTo(409);

        // 买家下单快照规格图；在途订单存在时即使下架也不允许删除商品
        var items = List.of(Map.of("skuId", skuId, "quantity", 1));
        var quote = data(request(buyer, "POST", "/api/v1/commerce/orders/quote", Map.of("items", items))).get(0);
        var total = Map.of("merchantId", quote.path("merchantId").asLong(), "totalAmount", quote.path("totalAmount").asText(),
                "totalPoints", quote.path("totalPoints").asLong());
        var checkout = request(buyer, "POST", "/api/v1/checkouts", Map.of("items", items, "confirmedTotals", List.of(total)));
        assertThat(checkout.statusCode()).as(checkout.body()).isEqualTo(200);
        JsonNode orderNode = data(checkout).get(0);
        long orderId = orderNode.path("id").asLong();
        var snapshot = data(request(buyer, "GET", "/api/v1/commerce/orders/" + orderId, null)).path("order");
        assertThat(snapshot.path("lines").get(0).path("imageUrl").asText()).isEqualTo(skuUrl);

        assertThat(request(seller, "POST", "/api/v1/commerce/merchant/products/" + productId + "/delist", null).statusCode()).isEqualTo(200);
        assertThat(request(seller, "DELETE", "/api/v1/commerce/merchant/products/" + productId, null).statusCode()).isEqualTo(409);

        // 订单经真实支付、发货、确认收货完结后，允许商户彻底删除已下架商品，且买家仍可读取历史快照图
        assertThat(request(buyer, "POST", "/api/v1/commerce/orders/" + orderId + "/pay", Map.of("method", "POINTS")).statusCode()).isEqualTo(200);
        assertThat(request(seller, "DELETE", "/api/v1/commerce/merchant/products/" + productId, null).statusCode()).isEqualTo(409);
        assertThat(request(seller, "POST", "/api/v1/commerce/merchant/orders/" + orderId + "/ship",
                Map.of("carrier", "顺丰速运", "trackingNo", "SF1234567890")).statusCode()).isEqualTo(200);
        assertThat(request(seller, "DELETE", "/api/v1/commerce/merchant/products/" + productId, null).statusCode()).isEqualTo(409);
        assertThat(request(buyer, "POST", "/api/v1/commerce/orders/" + orderId + "/receipt", Map.of()).statusCode()).isEqualTo(200);
        assertThat(request(seller, "DELETE", "/api/v1/commerce/merchant/products/" + productId, null).statusCode()).isEqualTo(204);

        var buyerOrder = request(buyer, "GET", "/api/v1/commerce/orders/" + orderId, null);
        assertThat(buyerOrder.statusCode()).isEqualTo(200);
        assertThat(data(buyerOrder).path("order").path("lines").get(0).path("imageUrl").asText()).isEqualTo(skuUrl);
        assertThat(request(buyer, "POST", "/api/v1/media/" + skuAsset + "/grants",
                Map.of("purpose", "PREVIEW")).statusCode()).isEqualTo(200);
        assertThat(request(seller, "DELETE", "/api/v1/media/" + skuAsset, null).statusCode()).isEqualTo(409);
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
        if (path.equals("/api/v1/checkouts")) request.header("Idempotency-Key", "image-snapshot-checkout");
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
