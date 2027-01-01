package com.eypasoft.euframe;

import com.eypasoft.euframe.user.identity.adapter.in.web.dto.RegisterRequest;
import com.eypasoft.euframe.user.identity.application.AuthService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 验证店面商品列表的货币、价格区间、有货筛选、积分排序以及 400 参数校验。 */
class StorefrontFilterHttpIntegrationTest extends ApplicationHttpTestSupport {

    private final ObjectMapper json = JsonMapper.builder().build();
    private final HttpClient guest = HttpClient.newHttpClient();

    @Test
    void filtersAndPointsSortingAndValidationWorkEndToEnd(@Autowired JdbcTemplate jdbc, @Autowired AuthService auth) throws Exception {
        long ownerId = register("storefrontfilterowner", auth);
        long merchantId = insertMerchant(jdbc, ownerId);

        long cashInRange = insertProduct(jdbc, merchantId, "现金50有货");
        insertSku(jdbc, cashInRange, "标准款", new BigDecimal("50.00"), null, 10, true);

        long cashSoldOut = insertProduct(jdbc, merchantId, "现金50售罄");
        insertSku(jdbc, cashSoldOut, "售罄款", new BigDecimal("50.00"), null, 0, true);

        long cashExpensive = insertProduct(jdbc, merchantId, "现金180有货");
        insertSku(jdbc, cashExpensive, "高价款", new BigDecimal("180.00"), null, 5, true);

        long pointsAffordable = insertProduct(jdbc, merchantId, "积分300有货");
        insertSku(jdbc, pointsAffordable, "兑换款", null, 300L, 12, true);

        long pointsUnlimited = insertProduct(jdbc, merchantId, "积分150不限量");
        insertSku(jdbc, pointsUnlimited, "永久款", null, 150L, null, true);

        long pointsSoldOut = insertProduct(jdbc, merchantId, "积分200售罄");
        insertSku(jdbc, pointsSoldOut, "售罄款", null, 200L, 0, true);

        long pointsHigh = insertProduct(jdbc, merchantId, "积分900有货");
        insertSku(jdbc, pointsHigh, "限定款", null, 900L, 3, true);

        // 1. Points + maxPrice=500 + inStockOnly=true（大小写不敏感）
        JsonNode pointsFiltered = getData("/api/v1/commerce/storefront/products?merchantId=" + merchantId
                + "&currencyType=points&maxPrice=500&inStockOnly=true");
        assertThat(titles(pointsFiltered)).containsExactlyInAnyOrder("积分300有货", "积分150不限量");

        // 2. Points + sort=price_asc / price_desc
        JsonNode pointsAsc = getData("/api/v1/commerce/storefront/products?merchantId=" + merchantId
                + "&currencyType=POINTS&sort=price_asc");
        assertThat(titles(pointsAsc)).containsExactly("积分150不限量", "积分200售罄", "积分300有货", "积分900有货");

        JsonNode pointsDesc = getData("/api/v1/commerce/storefront/products?merchantId=" + merchantId
                + "&currencyType=POINTS&sort=price_desc");
        assertThat(titles(pointsDesc)).containsExactly("积分900有货", "积分300有货", "积分200售罄", "积分150不限量");

        // 3. Cash + minPrice=20 + maxPrice=100 + inStockOnly=true
        JsonNode cashFiltered = getData("/api/v1/commerce/storefront/products?merchantId=" + merchantId
                + "&currencyType=CASH&minPrice=20&maxPrice=100&inStockOnly=true");
        assertThat(titles(cashFiltered)).containsExactly("现金50有货");

        // 4. 向后兼容：不传新参数时仍返回该商户全部在售商品
        JsonNode unfiltered = getData("/api/v1/commerce/storefront/products?merchantId=" + merchantId);
        assertThat(unfiltered.path("totalElements").asLong()).isEqualTo(7L);

        // 5. 非法参数返回 HTTP 400 + 一致的 BusinessException problem payload
        assertBadRequest("/api/v1/commerce/storefront/products?currencyType=GOLD", "commerce.storefront.invalid_currency_type");
        assertBadRequest("/api/v1/commerce/storefront/products?minPrice=-1", "commerce.storefront.invalid_price_range");
        assertBadRequest("/api/v1/commerce/storefront/products?maxPrice=-0.5", "commerce.storefront.invalid_price_range");
        assertBadRequest("/api/v1/commerce/storefront/products?minPrice=100&maxPrice=50", "commerce.storefront.invalid_price_range");
        assertBadRequest("/api/v1/commerce/storefront/products?sort=unknown", "commerce.storefront.invalid_sort");

        // 6. sales_desc 与 rating_desc 排序（含筛选组合与大小写不敏感）
        long buyerId = register("storefrontsortbuyer", auth);
        insertPaidOrderLine(jdbc, "HTTP-SORT-1", buyerId, merchantId, cashExpensive, 8);
        insertPaidOrderLine(jdbc, "HTTP-SORT-2", buyerId, merchantId, cashInRange, 3);
        jdbc.update("INSERT INTO commerce.product_evaluation(product_id, author_user_id, score, content) VALUES (?, ?, 5, '好评')",
                cashInRange, buyerId);
        jdbc.update("INSERT INTO commerce.product_evaluation(product_id, author_user_id, score, content) VALUES (?, ?, 4, '不错')",
                cashExpensive, buyerId);

        JsonNode salesSorted = getData("/api/v1/commerce/storefront/products?merchantId=" + merchantId
                + "&currencyType=CASH&inStockOnly=true&sort=sales_desc");
        assertThat(titles(salesSorted)).containsExactly("现金180有货", "现金50有货");

        JsonNode ratingSorted = getData("/api/v1/commerce/storefront/products?merchantId=" + merchantId
                + "&currencyType=CASH&inStockOnly=true&sort=RATING_DESC");
        assertThat(titles(ratingSorted)).containsExactly("现金50有货", "现金180有货");
    }

    private static void insertPaidOrderLine(JdbcTemplate jdbc, String orderNo, long buyerId, long merchantId,
                                            long productId, int quantity) {
        long orderId = jdbc.queryForObject("""
                INSERT INTO commerce.shop_order(order_no, buyer_user_id, merchant_id, status, total_amount, total_points,
                    payment_method, paid_at)
                VALUES (?, ?, ?, 'FULFILLED', ?, 0, 'BALANCE', now()) RETURNING id
                """, Long.class, orderNo, buyerId, merchantId, BigDecimal.valueOf(10L * quantity));
        jdbc.update("""
                INSERT INTO commerce.order_line(order_id, product_id, product_title, sku_name, unit_price_amount, quantity,
                    line_total_amount, line_total_points)
                VALUES (?, ?, '测试商品', '标准款', 10.00, ?, ?, 0)
                """, orderId, productId, quantity, BigDecimal.valueOf(10L * quantity));
    }

    private void assertBadRequest(String path, String expectedCode) throws Exception {
        HttpResponse<String> response = get(path);
        assertThat(response.statusCode()).isEqualTo(400);
        JsonNode body = json.readTree(response.body());
        assertThat(body.path("code").asText()).isEqualTo(expectedCode);
    }

    private JsonNode getData(String path) throws Exception {
        HttpResponse<String> response = get(path);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return json.readTree(response.body()).path("data");
    }

    private HttpResponse<String> get(String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .GET()
                .build();
        return guest.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static List<String> titles(JsonNode pageData) {
        List<String> result = new ArrayList<>();
        pageData.path("content").forEach(item -> result.add(item.path("title").asText()));
        return result;
    }

    private static long register(String username, AuthService auth) {
        var registration = new RegisterRequest();
        registration.setUsername(username);
        registration.setEmail(username + "@example.test");
        registration.setPassword("Password1234");
        return auth.register(registration.toCommand()).id();
    }

    private static long insertMerchant(JdbcTemplate jdbc, long ownerId) {
        return jdbc.queryForObject(
                "INSERT INTO commerce.merchant(owner_user_id, display_name) VALUES (?, '筛选测试店') RETURNING id",
                Long.class, ownerId);
    }

    private static long insertProduct(JdbcTemplate jdbc, long merchantId, String title) {
        return jdbc.queryForObject(
                "INSERT INTO commerce.product(merchant_id, title, status, listed_at) VALUES (?, ?, 'LISTED', now()) RETURNING id",
                Long.class, merchantId, title);
    }

    private static void insertSku(JdbcTemplate jdbc, long productId, String name, BigDecimal priceAmount,
                                  Long pricePoints, Integer stockQuantity, boolean active) {
        jdbc.update("""
                INSERT INTO commerce.product_sku(product_id, display_name, price_amount, price_points, stock_quantity, is_active)
                VALUES (?, ?, ?, ?, ?, ?)
                """, productId, name, priceAmount, pricePoints, stockQuantity, active);
    }
}
