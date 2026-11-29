package com.eypasoft.euframe;

import java.nio.file.Path;
import java.nio.file.Files;
import java.util.Locale;
import java.util.HashMap;
import java.util.Set;
import java.util.List;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderStoragePort;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class ApiPlatformHttpIntegrationTest extends ApplicationHttpTestSupport {
    private final HttpClient http = HttpClient.newHttpClient();
    private final ObjectMapper json = new ObjectMapper();
    @Autowired private JdbcTemplate jdbc;
    @Autowired private com.eypasoft.euframe.system.service.SysConfigService settings;

    @Test
    void applicationCatalogHonorsVisibilityOwnershipRotationAndRevocation() throws Exception {
        String cookie = login("catalogowner");
        String other = login("catalogother");
        var created = json("POST", "/api/v1/me/applications", cookie, Map.of("name", "Catalog reader"));
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        var client = data(created);
        String resource = "/api/v1/me/applications/" + client.path("clientId").asText();
        String basic = basic(client);
        String bearer = token(basic, Map.of("grant_type", "client_credentials", "scope", "catalog:read")).path("access_token").asText();
        String auth = "Bearer " + bearer;
        long owner = jdbc.queryForObject("SELECT id FROM identity.user_account WHERE username='catalogowner'", Long.class);
        long general = work(owner, "PUBLIC", "GENERAL");
        long mature = work(owner, "PUBLIC", "MATURE");
        long teen = work(owner, "PUBLIC", "TEEN");
        for (long excluded : new long[]{work(owner, "PUBLIC", "ADULT"), work(owner, "PRIVATE", "GENERAL"),
                work(owner, "UNLISTED", "GENERAL"), work(owner, "MEMBERS_ONLY", "GENERAL")}) {
            var denied = get("/api/v1/articles/" + excluded, auth);
            assertThat(denied.statusCode()).as(denied.body()).isEqualTo(404);
            assertThat(denied.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/problem+json");
            assertThat(tree(denied).path("requestId").asText()).isEqualTo(denied.headers().firstValue("X-Request-ID").orElseThrow());
        }
        for (long id : new long[]{general, mature, teen}) {
            var item = data(get("/api/v1/articles/" + id, auth));
            assertThat(item.path("id").isTextual()).isTrue();
            assertThat(item.has("bodyHtml") || item.has("downloads") || item.has("authorId")).isFalse();
        }
        var first = tree(get("/api/v1/articles?type=VIDEO&pageSize=1", auth));
        assertThat(first.path("data").size()).isOne();
        String next = first.path("nextPageToken").textValue();
        assertThat(next).isNotBlank();
        var second = tree(get("/api/v1/articles?type=VIDEO&pageSize=1&pageToken=" + next, auth));
        assertThat(first.at("/data/0/id")).isNotEqualTo(second.at("/data/0/id"));
        assertThat(get("/api/v1/articles?type=MUSIC&pageToken=" + next, auth).statusCode()).isEqualTo(400);
        assertThat(get("/api/v1/taxonomy", auth).statusCode()).isEqualTo(200);
        settings.saveConfig("feature_modules", null, Map.of("video", false), null);
        try {
            assertThat(get("/api/v1/articles/" + general, auth).statusCode()).isEqualTo(404);
            assertThat(tree(get("/api/v1/articles?type=VIDEO", auth)).path("data").size()).isZero();
        } finally {
            settings.saveConfig("feature_modules", null, Map.of("video", true), null);
        }
        settings.saveConfig("user_policy", null, Map.of("allowGuestBrowse", false), null);
        try {
            assertThat(get("/api/v1/articles", auth).statusCode()).isEqualTo(403);
        } finally {
            settings.saveConfig("user_policy", null, Map.of("allowGuestBrowse", true), null);
        }
        assertThat(get("/api/v1/me/profile", auth).statusCode()).isEqualTo(403);
        assertThat(get("/api/v1/me/profile", auth).statusCode()).isEqualTo(403);
        assertThat(json("DELETE", resource, other, null).statusCode()).isEqualTo(404);
        assertThat(get("/api/v1/me/applications", cookie).body()).doesNotContain(client.path("clientSecret").asText());
        var rotated = data(json("POST", resource + "/secret", cookie, null));
        assertThat(get("/api/v1/taxonomy", auth).statusCode()).isEqualTo(401);
        assertThat(form("/api/oauth/token", basic, Map.of("grant_type", "client_credentials")).statusCode()).isEqualTo(401);
        String replacement = token(basic(rotated), Map.of("grant_type", "client_credentials")).path("access_token").asText();
        assertThat(form("/api/oauth/revoke", basic(rotated), Map.of("token", replacement)).statusCode()).isEqualTo(200);
        assertThat(get("/api/v1/taxonomy", "Bearer " + replacement).statusCode()).isEqualTo(401);
        assertThat(json("DELETE", resource, cookie, null).statusCode()).isEqualTo(204);
        assertThat(form("/api/oauth/token", basic(rotated), Map.of("grant_type", "client_credentials")).statusCode()).isEqualTo(401);
        assertThat(get("/api/v1/users/9223372036854775807", null).statusCode()).isEqualTo(404);
    }

    @Test
    void passwordLoginAndNativeRefreshRequireNoBrowserSessionOrRedirect() throws Exception {
        String cookie = login("nativeperson");
        String base = "/api/v1/auth/native/sessions";
        // Use a fresh client with no Cookie, browser state, CSRF header or app secret.
        var credentials = Map.of("account", "nativeperson", "password", "Password1234");
        assertThat(nativePost(base, Map.of("account", "nativeperson", "password", "WrongPassword123")).statusCode()).isEqualTo(401);
        var login = nativePost(base, credentials);
        assertThat(login.statusCode()).as("native login").isEqualTo(200);
        assertThat(login.headers().allValues("Set-Cookie")).isEmpty();
        assertThat(login.headers().firstValue("Location")).isEmpty();
        assertThat(login.headers().firstValue("Cache-Control").orElseThrow()).contains("no-store");
        var issued = data(login);
        assertThat(issued.path("expiresIn").asInt()).isEqualTo(900);
        String access = "Bearer " + issued.path("accessToken").asText();
        assertThat(data(get("/api/v1/me/profile", access)).path("username").asText()).isEqualTo("nativeperson");
        var mixed = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/me/profile"))
                .header("Cookie", cookie).header("Authorization", access).build();
        assertThat(http.send(mixed, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(400);
        assertThat(json("POST", "/api/v1/auth/logout", access, Map.of()).statusCode()).isEqualTo(403);
        assertThat(data(json("PATCH", "/api/v1/me/profile", access, Map.of("nickname", "Native"))).path("nickname").asText()).isEqualTo("Native");
        assertThat(json("PATCH", "/api/v1/me/profile", access, Map.of("role", "ADMIN")).statusCode()).isEqualTo(400);
        assertThat(json("POST", "/api/v1/auth/socket/ticket", access, null).statusCode()).isEqualTo(200);
        jdbc.update("UPDATE identity.user_account SET role='ADMIN' WHERE username='nativeperson'");
        assertThat(get("/api/v1/admin/dashboard/stats", cookie).statusCode()).isEqualTo(200);
        assertThat(get("/api/v1/admin/dashboard/stats", access).statusCode()).isEqualTo(403);
        assertThat(get("/api/v1/me/applications", access).statusCode()).isEqualTo(403);
        String refresh = issued.path("refreshToken").asText();
        assertThat(json("POST", "/api/v1/auth/refresh", "euframe_refresh=" + refresh, Map.of()).statusCode()).isEqualTo(401);
        var rotation = nativePost(base + "/refresh", Map.of("refreshToken", refresh));
        assertThat(rotation.statusCode()).isEqualTo(200);
        String next = data(rotation).path("refreshToken").asText();
        assertThat(next).isNotBlank().isNotEqualTo(refresh);
        assertThat(nativePost(base + "/refresh", Map.of("refreshToken", refresh)).statusCode()).isEqualTo(401);
        assertThat(get("/api/v1/me/profile", "Bearer " + data(rotation).path("accessToken").asText()).statusCode()).isEqualTo(401);
        var independent = data(nativePost(base, credentials));
        assertThat(nativePost(base + "/revoke", Map.of("refreshToken", independent.path("refreshToken").asText())).statusCode()).isEqualTo(204);
        assertThat(get("/api/v1/me/profile", "Bearer " + independent.path("accessToken").asText()).statusCode()).isEqualTo(401);
        assertThat(get("/api/v1/me/profile", cookie).statusCode()).isEqualTo(200);
        assertThat(tree(form("/api/oauth/token", null, Map.of("grant_type", "password"))).path("error").asText()).isEqualTo("unsupported_grant_type");
    }

    @Test
    void webAndNativePasswordAttemptsShareOneAccountLimit() throws Exception {
        login("sharedattempts");
        var wrong = Map.of("account", "sharedattempts", "password", "incorrect");
        for (int i = 0; i < 4; i++) {
            var response = i % 2 == 0 ? nativePost("/api/v1/auth/native/sessions", wrong)
                    : json("POST", "/api/v1/auth/login", null, wrong);
            assertThat(response.statusCode()).isEqualTo(401);
            assertThat(tree(response).path("code").asText()).isEqualTo("auth.invalid_credentials");
        }
        var valid = Map.of("account", "sharedattempts", "password", "Password1234");
        assertThat(nativePost("/api/v1/auth/native/sessions", valid).statusCode()).isEqualTo(429);
        assertThat(json("POST", "/api/v1/auth/login", null, valid).statusCode()).isEqualTo(429);
    }

    private HttpResponse<String> nativePost(String path, Object body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void allFirstPartyJsonUsesTheSameResourceAndProblemFormats() throws Exception {
        String cookie = login("representation");
        var profile = tree(get("/api/v1/me/profile", cookie));
        assertThat(profile.properties()).hasSize(1);
        var unsupported = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/me/profile"))
                .header("Cookie", cookie).header("Accept", "application/vnd.euframe.resource+json").build();
        assertThat(http.send(unsupported, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(406);
        assertThat(profile.path("data").path("username").asText()).isEqualTo("representation");
        var missing = get("/api/v1/users/9223372036854775807", cookie);
        assertThat(missing.statusCode()).isEqualTo(404);
        assertThat(missing.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/problem+json");
        assertThat(tree(missing).path("code").asText()).isEqualTo("api.not_found");
        assertThat(tree(missing).has("businessCode")).isFalse();
        assertThat(get("/api/users/me", cookie).statusCode()).isGreaterThanOrEqualTo(400);
        assertThat(get("/api/oauth/authorize", cookie).statusCode()).isGreaterThanOrEqualTo(400);
    }

    @Test
    void addressCreationAndDeletionUseTheDeclaredHttpContracts() throws Exception {
        String cookie = login("addresscontract");
        var collection = "/api/v1/commerce/addresses";
        var created = json("POST", collection, cookie, Map.of(
                "receiverName", "Buyer", "receiverPhone", "13800000000",
                "province", "Zhejiang", "city", "Hangzhou", "detail", "101 Example Road"));
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        String member = collection + "/" + data(created).path("id").asText();
        assertThat(created.headers().firstValue("Location")).contains(member);

        var deleted = json("DELETE", member, cookie, null);
        assertThat(deleted.statusCode()).as(deleted.body()).isEqualTo(204);
        assertThat(deleted.body()).isEmpty();
        assertThat(data(get(collection, cookie)).size()).isZero();
    }

    @Test
    void developerAndInternalSpecificationsDescribeTheirOwnAudiences() throws Exception {
        var publicSpec = tree(get("/api/v1/openapi.json", null));
        assertThat(publicSpec.at("/paths").size()).isEqualTo(3);
        var site = tree(get("/v3/api-docs/site", null));
        assertThat(site.at("/paths/~1api~1v1~1articles/get/x-audience").asText()).isEqualTo("catalog");
        assertThat(site.at("/paths/~1api~1v1~1me~1profile/get/security").isArray()).isTrue();
        var createAddress = site.at("/paths/~1api~1v1~1commerce~1addresses/post/responses");
        assertThat(createAddress.has("201")).isTrue();
        assertThat(createAddress.has("200")).isFalse();
        var deleteAddress = site.at("/paths/~1api~1v1~1commerce~1addresses~1{addressId}/delete/responses");
        assertThat(deleteAddress.has("204")).isTrue();
        assertThat(deleteAddress.path("204").has("content")).isFalse();
        assertThat(site.at("/paths/~1api~1v1~1media~1uploads/post/responses/201/headers").has("Location")).isTrue();
        var mediaRead = site.at("/paths/~1api~1v1~1media~1{assetId}~1content/get/responses");
        assertThat(mediaRead.at("/206/headers").has("Content-Range")).isTrue();
        assertThat(mediaRead.at("/307/headers").has("Location")).isTrue();
        String profileSchema = site.at("/paths/~1api~1v1~1me~1profile/get/responses/200/content/application~1json/schema/$ref").asText();
        assertThat(profileSchema).startsWith("#/components/schemas/");
        var envelope = site.at(profileSchema.substring(1)).path("properties");
        assertThat(envelope.has("data")).isTrue();
        assertThat(envelope.size()).isEqualTo(1);
        assertThat(site.at("/paths/~1api~1v1~1me~1profile/get/responses/default/content/application~1problem+json/schema/$ref").asText())
                .isEqualTo("#/components/schemas/ApiProblem");
        assertThat(site.at("/paths/~1api~1v1~1forum~1topics~1mine/get/x-url-access").asText()).isEqualTo("USER");
        assertThat(site.at("/paths/~1api~1v1~1admin~1users").isMissingNode()).isTrue();
        var operations = tree(get("/v3/api-docs/operations", null));
        assertThat(operations.at("/paths/~1api~1v1~1admin~1users/get/x-url-access").asText()).isEqualTo("EDITOR");
        var protocol = tree(get("/v3/api-docs/protocols", null));
        assertThat(protocol.at("/paths/~1api~1oauth~1token/post/security").isArray()).isTrue();
        var documented = new HashMap<String, Set<String>>();
        for (JsonNode group : List.of(site, operations, protocol)) {
            group.path("paths").properties().forEach(route -> route.getValue().properties().forEach(entry -> {
                var responses = entry.getValue().path("responses");
                if (!responses.isObject()) return;
                var success = responses.properties().stream().map(Map.Entry::getKey)
                        .filter(code -> code.matches("[23][0-9]{2}")).collect(Collectors.toSet());
                String key = entry.getKey().toUpperCase(Locale.ROOT) + " " + route.getKey();
                assertThat(documented.put(key, success)).as("single OpenAPI group for %s", key).isNull();
                if (responses.has("204")) assertThat(responses.path("204").has("content")).as(key).isFalse();
            }));
        }
        var inventory = Files.readAllLines(Path.of("..", "doc", "api", "operations.tsv"));
        for (String line : inventory.subList(1, inventory.size())) {
            String[] fields = line.split("\\t");
            String key = fields[1] + " " + fields[0];
            assertThat(documented.remove(key)).as("documented success statuses for %s", key)
                    .isEqualTo(Set.of(fields[6].split(",")));
        }
        assertThat(documented).isEmpty();
    }

    @Test
    void concurrentCheckoutReceiptsCommitOneIntentAndRollBackFailedAttempts(
            @Autowired OrderStoragePort orders, @Autowired TransactionTemplate transactions) throws Exception {
        String cookie = login("receiptbuyer");
        long buyer = data(get("/api/v1/me/profile", cookie)).path("id").asLong();
        var start = new java.util.concurrent.CountDownLatch(1);
        try (var executor = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> {
                start.await();
                return transactions.execute(tx -> orders.reserveCheckout(buyer, "raced", "a".repeat(64)));
            });
            var second = executor.submit(() -> {
                start.await();
                return transactions.execute(tx -> orders.reserveCheckout(buyer, "raced", "b".repeat(64)));
            });
            start.countDown();
            assertThat(first.get(10, java.util.concurrent.TimeUnit.SECONDS)).isNotEqualTo(second.get(10, java.util.concurrent.TimeUnit.SECONDS));
        }
        String hash = jdbc.queryForObject("SELECT request_hash FROM commerce.checkout_receipt WHERE buyer_id=? AND request_key='raced'", String.class, buyer);
        Boolean replayed = transactions.execute(tx -> orders.reserveCheckout(buyer, "raced", hash));
        assertThat(replayed).isTrue();
        transactions.executeWithoutResult(tx -> {
            assertThat(orders.reserveCheckout(buyer, "rolled-back", "a".repeat(64))).isTrue();
            tx.setRollbackOnly();
        });
        Boolean retried = transactions.execute(tx -> orders.reserveCheckout(buyer, "rolled-back", "b".repeat(64)));
        assertThat(retried).isTrue();
        assertThat(json("POST", "/api/v1/checkouts", cookie, Map.of()).statusCode()).isEqualTo(400);
    }

    @Test
    void confirmedCheckoutReturnsAnExactReceiptAcrossNetworkRetries() throws Exception {
        String buyer = login("checkoutnative");
        login("checkoutvendor");
        long buyerId = data(get("/api/v1/me/profile", buyer)).path("id").asLong();
        long owner = jdbc.queryForObject("SELECT id FROM identity.user_account WHERE username='checkoutvendor'", Long.class);
        long shop = jdbc.queryForObject("INSERT INTO commerce.merchant(owner_user_id, display_name) VALUES (?, 'Checkout shop') RETURNING id",
                Long.class, owner);
        long product = jdbc.queryForObject("INSERT INTO commerce.product(merchant_id,title,status,listed_at) VALUES (?,'Toy','LISTED',now()) RETURNING id",
                Long.class, shop);
        long sku = jdbc.queryForObject("""
                INSERT INTO commerce.product_sku(product_id,display_name,price_amount,stock_quantity) VALUES (?,'Standard',19.90,5) RETURNING id
                """, Long.class, product);
        jdbc.update("""
                INSERT INTO commerce.shipping_address(user_id,receiver_name,receiver_phone,province,city,district,detail,is_default)
                VALUES (?,'Buyer','13800000000','P','C','D','Test street',true)
                """, buyerId);
        var items = java.util.List.of(Map.of("skuId", sku, "quantity", 1));
        JsonNode quote = data(json("POST", "/api/v1/commerce/orders/quote", buyer, Map.of("items", items))).get(0);
        var totals = java.util.List.of(Map.of("merchantId", shop, "totalAmount", quote.path("totalAmount").asText(),
                "totalPoints", quote.path("totalPoints").asLong()));
        var payload = Map.of("items", items, "confirmedTotals", totals);
        var first = checkout(buyer, payload);
        assertThat(first.statusCode()).as(first.body()).isEqualTo(200);
        var receipt = data(first).get(0);
        assertThat(receipt.path("id").isTextual()).isTrue();
        assertThat(receipt.path("currency").asText()).isEqualTo("CNY");
        assertThat(receipt.path("totalAmount").isTextual()).isTrue();
        assertThat(receipt.path("cashPayable").asBoolean()).isTrue();
        assertThat(receipt.has("shipment")).isFalse();
        assertThat(data(checkout(buyer, payload))).isEqualTo(data(first));
        var conflict = checkout(buyer, Map.of("items", java.util.List.of(Map.of("skuId", sku, "quantity", 2)), "confirmedTotals", totals));
        assertThat(conflict.statusCode()).isEqualTo(409);
        assertThat(tree(conflict).path("code").asText()).isEqualTo("commerce.order.idempotency_conflict");
        assertThat(jdbc.queryForObject("SELECT stock_quantity FROM commerce.product_sku WHERE id=?", Integer.class, sku)).isEqualTo(4);
    }

    private HttpResponse<String> checkout(String cookie, Object payload) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/checkouts"))
                .header("Idempotency-Key", "fixture-checkout").header("Cookie", cookie)
                .header("X-EUFrame-CSRF", "1").header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload))).build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private long work(long owner, String visibility, String rating) {
        return jdbc.queryForObject("""
                INSERT INTO content.article(author_id,article_type,status,visibility,content_rating,title,body_html,published_at)
                VALUES (?,'VIDEO','PUBLISHED',?,?,'Catalog work','Protected text',now()) RETURNING id
                """, Long.class, owner, visibility, rating);
    }

    private String login(String name) throws Exception {
        var account = Map.of("username", name, "email", name + "@example.test", "password", "Password1234");
        var registered = json("POST", "/api/v1/auth/register", null, account);
        assertThat(registered.statusCode()).as(registered.body()).isEqualTo(201);
        var login = json("POST", "/api/v1/auth/login", null, Map.of("account", name, "password", "Password1234"));
        return login.headers().allValues("Set-Cookie").stream().filter(c -> c.startsWith("euframe_token="))
                .map(c -> c.split(";", 2)[0]).findFirst().orElseThrow();
    }

    private String basic(JsonNode client) {
        String value = client.path("clientId").asText() + ":" + client.path("clientSecret").asText();
        return "Basic " + Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.US_ASCII));
    }

    private JsonNode token(String authorization, Map<String, String> fields) throws Exception {
        var issued = form("/api/oauth/token", authorization, fields);
        assertThat(issued.statusCode()).as("OAuth token response").isEqualTo(200);
        return tree(issued);
    }

    private HttpResponse<String> form(String path, String authorization, Map<String, String> fields) throws Exception {
        return send("POST", path, authorization, "application/x-www-form-urlencoded", encode(fields));
    }

    private static String encode(Map<String, String> fields) {
        return fields.entrySet().stream().map(entry -> entry.getKey() + "=" + URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
    }

    private HttpResponse<String> get(String path, String authorization) throws Exception {
        return send("GET", path, authorization, "application/json", null);
    }

    private HttpResponse<String> json(String method, String path, String authorization, Object body) throws Exception {
        return send(method, path, authorization, "application/json", body == null ? null : json.writeValueAsString(body));
    }

    private HttpResponse<String> send(String method, String path, String auth, String type, String body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).header("Content-Type", type);
        if (auth != null) request.header(auth.startsWith("euframe_") ? "Cookie" : "Authorization", auth);
        if (type.equals("application/json")) request.header("X-EUFrame-CSRF", "1");
        return http.send(request.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode tree(HttpResponse<String> response) throws Exception { return json.readTree(response.body()); }
    private JsonNode data(HttpResponse<String> response) throws Exception { return tree(response).path("data"); }
}
