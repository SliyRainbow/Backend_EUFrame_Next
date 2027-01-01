package com.eypasoft.euframe;

import com.eypasoft.euframe.user.identity.adapter.in.web.dto.RegisterRequest;
import com.eypasoft.euframe.user.identity.application.AuthService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;

/** 验证公开个人资料接口对创作者店铺摘要的展示与非公开店铺的隐藏规则。 */
class UserProfileStorefrontHttpIntegrationTest extends ApplicationHttpTestSupport {

    private final ObjectMapper json = JsonMapper.builder().build();
    private final HttpClient guest = HttpClient.newHttpClient();

    @Test
    void profileExposesStorefrontOnlyForActiveMerchantWithPublicStatus(
            @Autowired JdbcTemplate jdbc, @Autowired AuthService auth) throws Exception {
        long activeCreatorId = register("storefrontcreator1", auth);
        long nonMerchantId = register("storefrontplain1", auth);
        long suspendedCreatorId = register("storefrontsusp1", auth);
        long closedCreatorId = register("storefrontclosed1", auth);

        long activeMerchantId = insertMerchant(jdbc, activeCreatorId, "星河手作工坊", "ACTIVE");
        insertProduct(jdbc, activeMerchantId, "在售徽章", "LISTED");
        insertProduct(jdbc, activeMerchantId, "在售立牌", "LISTED");
        insertProduct(jdbc, activeMerchantId, "草稿商品", "DRAFT");
        insertProduct(jdbc, activeMerchantId, "下架商品", "DELISTED");

        long suspendedMerchantId = insertMerchant(jdbc, suspendedCreatorId, "暂停营业店", "SUSPENDED");
        insertProduct(jdbc, suspendedMerchantId, "暂停店在售款", "LISTED");

        long closedMerchantId = insertMerchant(jdbc, closedCreatorId, "已关停店", "CLOSED");
        insertProduct(jdbc, closedMerchantId, "关停店在售款", "LISTED");

        JsonNode activeProfile = getProfile(activeCreatorId);
        JsonNode storefront = activeProfile.path("storefront");
        assertThat(storefront.isObject()).isTrue();
        assertThat(storefront.path("merchantId").isTextual()).isTrue();
        assertThat(storefront.path("merchantId").asText()).isEqualTo(Long.toString(activeMerchantId));
        assertThat(storefront.path("shopName").asText()).isEqualTo("星河手作工坊");
        assertThat(storefront.path("activeProductCount").asLong()).isEqualTo(2L);

        assertThat(getProfile(nonMerchantId).path("storefront").isNull()).isTrue();
        assertThat(getProfile(suspendedCreatorId).path("storefront").isNull()).isTrue();
        assertThat(getProfile(closedCreatorId).path("storefront").isNull()).isTrue();
    }

    private JsonNode getProfile(long userId) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(
                URI.create("http://127.0.0.1:" + port + "/api/v1/users/" + userId)).GET().build();
        HttpResponse<String> response = guest.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return json.readTree(response.body()).path("data");
    }

    private static long register(String username, AuthService auth) {
        var registration = new RegisterRequest();
        registration.setUsername(username);
        registration.setEmail(username + "@example.test");
        registration.setPassword("Password1234");
        return auth.register(registration.toCommand()).id();
    }

    private static long insertMerchant(JdbcTemplate jdbc, long ownerId, String name, String status) {
        return jdbc.queryForObject(
                "INSERT INTO commerce.merchant(owner_user_id, display_name, status) VALUES (?, ?, ?) RETURNING id",
                Long.class, ownerId, name, status);
    }

    private static void insertProduct(JdbcTemplate jdbc, long merchantId, String title, String status) {
        jdbc.update(
                "INSERT INTO commerce.product(merchant_id, title, status, listed_at) VALUES (?, ?, ?, now())",
                merchantId, title, status);
    }
}
