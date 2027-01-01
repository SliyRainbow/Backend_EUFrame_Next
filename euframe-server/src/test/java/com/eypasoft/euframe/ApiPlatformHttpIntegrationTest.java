package com.eypasoft.euframe;

import com.eypasoft.euframe.commerce.order.application.port.out.OrderPersistencePort;
import com.eypasoft.euframe.user.developer.domain.PkceChallenge;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class ApiPlatformHttpIntegrationTest extends ApplicationHttpTestSupport {
    private final HttpClient http = HttpClient.newHttpClient();
    private final ObjectMapper json = JsonMapper.builder().build();
    @Autowired private JdbcTemplate jdbc;

    @Test
    void oauthAuthorizationCodePkceSupportsConfidentialAndPublicClientsWithRotationAndRevocation() throws Exception {
        String developerCookie = login("oauthdev");
        String playerCookie = login("oauthplayer");

        String callback = "https://third-party.example.test/oauth/callback";
        assertThat(json("POST", "/api/v1/me/applications", developerCookie,
                Map.of("name", "Unsafe redirect", "redirectUris", List.of("http://evil.example.test/cb"))).statusCode())
                .isEqualTo(400);

        var createdConfidential = json("POST", "/api/v1/me/applications", developerCookie,
                Map.of("name", "Pony Reader Web", "confidential", true, "redirectUris", List.of(callback)));
        assertThat(createdConfidential.statusCode()).as(createdConfidential.body()).isEqualTo(201);
        JsonNode confidentialApp = data(createdConfidential);
        String clientId = confidentialApp.path("clientId").asText();
        String basic = basic(confidentialApp);

        // Secret is shown only on creation/rotation, never in GET listings.
        assertThat(get("/api/v1/me/applications", developerCookie).body())
                .doesNotContain(confidentialApp.path("clientSecret").asText());

        String verifier = "v".repeat(64);
        String challenge = PkceChallenge.computeS256(verifier);

        // Unregistered redirect_uri must fail at inspection without ever producing a redirect target.
        assertThat(get("/api/v1/me/authorizations/requests?clientId=" + clientId
                + "&redirectUri=" + URLEncoder.encode("https://phishing.example.test/cb", StandardCharsets.UTF_8)
                + "&responseType=code&codeChallenge=" + challenge + "&codeChallengeMethod=S256", playerCookie).statusCode())
                .isEqualTo(400);

        var inspect = get("/api/v1/me/authorizations/requests?clientId=" + clientId
                + "&redirectUri=" + URLEncoder.encode(callback, StandardCharsets.UTF_8)
                + "&responseType=code&codeChallenge=" + challenge + "&codeChallengeMethod=S256", playerCookie);
        assertThat(inspect.statusCode()).as(inspect.body()).isEqualTo(200);
        assertThat(data(inspect).path("applicationName").asText()).isEqualTo("Pony Reader Web");
        assertThat(data(inspect).path("previouslyAuthorized").asBoolean()).isFalse();

        // User denial redirects with error=access_denied and no code.
        var denied = json("POST", "/api/v1/me/authorizations", playerCookie, Map.of(
                "clientId", clientId, "redirectUri", callback, "responseType", "code",
                "codeChallenge", challenge, "codeChallengeMethod", "S256", "state", "xyz-1", "approved", false));
        assertThat(denied.statusCode()).isEqualTo(200);
        assertThat(data(denied).path("redirectTo").asText()).contains("error=access_denied").contains("state=xyz-1");

        // User approval issues a single-use authorization code.
        var approved = json("POST", "/api/v1/me/authorizations", playerCookie, Map.of(
                "clientId", clientId, "redirectUri", callback, "responseType", "code",
                "codeChallenge", challenge, "codeChallengeMethod", "S256", "state", "xyz-2", "approved", true));
        assertThat(approved.statusCode()).as(approved.body()).isEqualTo(200);
        URI redirectTo = URI.create(data(approved).path("redirectTo").asText());
        Map<String, String> queryParams = parseQuery(redirectTo.getRawQuery());
        assertThat(queryParams).containsEntry("state", "xyz-2").containsKey("code");
        String code = queryParams.get("code");

        // Confidential client cannot exchange without Basic secret.
        assertThat(form("/api/oauth/token", null, Map.of(
                "grant_type", "authorization_code", "client_id", clientId, "code", code,
                "redirect_uri", callback, "code_verifier", verifier)).statusCode()).isEqualTo(401);

        JsonNode issued = token(basic, Map.of(
                "grant_type", "authorization_code", "code", code,
                "redirect_uri", callback, "code_verifier", verifier));
        assertThat(issued.path("expires_in").asInt()).isEqualTo(900);
        assertThat(issued.path("scope").asText()).isEqualTo("site:user");

        // Single-use code replay is rejected.
        assertThat(form("/api/oauth/token", basic, Map.of(
                "grant_type", "authorization_code", "code", code,
                "redirect_uri", callback, "code_verifier", verifier)).statusCode()).isEqualTo(400);

        String access = "Bearer " + issued.path("access_token").asText();
        assertThat(data(get("/api/v1/me/profile", access)).path("username").asText()).isEqualTo("oauthplayer");
        assertThat(json("PATCH", "/api/v1/me/profile", access, Map.of("nickname", "OAuth Player")).statusCode()).isEqualTo(200);
        assertThat(json("POST", "/api/v1/auth/socket/ticket", access, null).statusCode()).isEqualTo(200);

        // High-risk sovereignty & admin endpoints are strictly blocked on Bearer tokens even for an ADMIN user.
        jdbc.update("UPDATE identity.user_account SET role='ADMIN' WHERE username='oauthplayer'");
        assertThat(get("/api/v1/admin/dashboard/stats", playerCookie).statusCode()).isEqualTo(200);
        assertThat(get("/api/v1/admin/dashboard/stats", access).statusCode()).isEqualTo(403);
        assertThat(get("/api/v1/me/applications", access).statusCode()).isEqualTo(403);
        assertThat(get("/api/v1/me/tokens", access).statusCode()).isEqualTo(403);
        assertThat(get("/api/v1/me/authorizations", access).statusCode()).isEqualTo(403);
        assertThat(json("PUT", "/api/v1/me/password", access,
                Map.of("oldPassword", "Password1234", "newPassword", "NewPassword1234")).statusCode()).isEqualTo(403);
        assertThat(json("POST", "/api/v1/me/email/code", access,
                Map.of("email", "newmail@example.test")).statusCode()).isEqualTo(403);
        assertThat(json("POST", "/api/v1/auth/logout", access, Map.of()).statusCode()).isEqualTo(403);

        // Mixing Cookie and Bearer credentials in one request is rejected.
        var mixed = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/me/profile"))
                .header("Cookie", playerCookie).header("Authorization", access).build();
        assertThat(http.send(mixed, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(400);

        // Refresh rotation and reuse-theft family revocation.
        String firstRefresh = issued.path("refresh_token").asText();
        JsonNode rotated = token(basic, Map.of("grant_type", "refresh_token", "refresh_token", firstRefresh));
        String secondRefresh = rotated.path("refresh_token").asText();
        String secondAccess = "Bearer " + rotated.path("access_token").asText();
        assertThat(secondRefresh).isNotBlank().isNotEqualTo(firstRefresh);
        assertThat(get("/api/v1/me/profile", secondAccess).statusCode()).isEqualTo(200);
        // Replaying the already-rotated refresh token revokes the entire session family immediately.
        assertThat(form("/api/oauth/token", basic, Map.of("grant_type", "refresh_token", "refresh_token", firstRefresh)).statusCode())
                .isEqualTo(400);
        assertThat(get("/api/v1/me/profile", secondAccess).statusCode()).isEqualTo(401);

        // Public PKCE client (e.g. Official Mobile App or pure-SPA third-party frontend) needs no secret.
        String appCallback = "eqmemory://oauth/callback";
        var createdPublic = json("POST", "/api/v1/me/applications", developerCookie,
                Map.of("name", "Official Mobile Client", "confidential", false, "redirectUris", List.of(appCallback)));
        assertThat(createdPublic.statusCode()).as(createdPublic.body()).isEqualTo(201);
        JsonNode publicApp = data(createdPublic);
        assertThat(publicApp.path("clientSecret").isNull()).isTrue();
        String publicClientId = publicApp.path("clientId").asText();

        var publicApproved = json("POST", "/api/v1/me/authorizations", playerCookie, Map.of(
                "clientId", publicClientId, "redirectUri", appCallback, "responseType", "code",
                "codeChallenge", challenge, "codeChallengeMethod", "S256", "approved", true));
        String publicCode = parseQuery(URI.create(data(publicApproved).path("redirectTo").asText()).getRawQuery()).get("code");
        JsonNode publicIssued = token(null, Map.of(
                "grant_type", "authorization_code", "client_id", publicClientId, "code", publicCode,
                "redirect_uri", appCallback, "code_verifier", verifier));
        String publicAccess = "Bearer " + publicIssued.path("access_token").asText();
        assertThat(get("/api/v1/me/profile", publicAccess).statusCode()).isEqualTo(200);

        // User revokes authorization from their account dashboard -> active token immediately stops working.
        assertThat(data(get("/api/v1/me/authorizations", playerCookie)).size()).isEqualTo(2);
        assertThat(json("DELETE", "/api/v1/me/authorizations/" + publicClientId, playerCookie, null).statusCode()).isEqualTo(204);
        assertThat(get("/api/v1/me/profile", publicAccess).statusCode()).isEqualTo(401);

        // Legacy password grant and retired native session endpoints remain absent.
        assertThat(tree(form("/api/oauth/token", basic, Map.of("grant_type", "password"))).path("error").asText())
                .isEqualTo("unsupported_grant_type");
        assertThat(json("POST", "/api/v1/auth/native/sessions", null,
                Map.of("account", "oauthplayer", "password", "Password1234")).statusCode()).isGreaterThanOrEqualTo(400);
    }

    @Test
    void personalAccessTokensAndDualTrackCorsSupportScriptsAndCustomWebFrontendsSafely() throws Exception {
        String cookie = login("patdeveloper");
        var created = json("POST", "/api/v1/me/tokens", cookie, Map.of("name", "Sync Bot", "expiresInDays", 30));
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        JsonNode tokenData = data(created);
        String rawPat = tokenData.path("token").asText();
        String tokenId = tokenData.path("id").asText();
        assertThat(rawPat).startsWith("efp_");

        // Listing tokens never leaks the full raw token value.
        assertThat(get("/api/v1/me/tokens", cookie).body()).doesNotContain(rawPat);

        String bearer = "Bearer " + rawPat;
        assertThat(data(get("/api/v1/me/profile", bearer)).path("username").asText()).isEqualTo("patdeveloper");
        assertThat(json("POST", "/api/v1/auth/socket/ticket", bearer, null).statusCode()).isEqualTo(200);
        assertThat(get("/api/v1/me/tokens", bearer).statusCode()).isEqualTo(403);
        assertThat(json("PUT", "/api/v1/me/password", bearer,
                Map.of("oldPassword", "Password1234", "newPassword", "ChangedPass123")).statusCode()).isEqualTo(403);

        // Dual-track CORS: external custom web frontends get credential-free wildcard CORS on open endpoints,
        // while first-party login & sovereignty endpoints reject cross-origin browser requests.
        var openCors = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/me/profile"))
                .header("Origin", "https://custom-pony-ui.example.test")
                .header("Authorization", bearer)
                .GET().build();
        var openCorsRes = http.send(openCors, HttpResponse.BodyHandlers.ofString());
        assertThat(openCorsRes.statusCode()).isEqualTo(200);
        assertThat(openCorsRes.headers().firstValue("Access-Control-Allow-Origin")).contains("*");
        assertThat(openCorsRes.headers().firstValue("Access-Control-Allow-Credentials")).isEmpty();

        var loginPreflight = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/auth/login"))
                .header("Origin", "https://custom-pony-ui.example.test")
                .header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "content-type,x-euframe-csrf")
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody()).build();
        assertThat(http.send(loginPreflight, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(403);

        // Revoking the PAT immediately invalidates subsequent API requests.
        assertThat(json("DELETE", "/api/v1/me/tokens/" + tokenId, cookie, null).statusCode()).isEqualTo(204);
        assertThat(get("/api/v1/me/profile", bearer).statusCode()).isEqualTo(401);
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
        assertThat(publicSpec.at("/paths").size()).isGreaterThan(50);
        assertThat(publicSpec.at("/paths/~1api~1v1~1me~1profile/get/security").isArray()).isTrue();
        assertThat(publicSpec.at("/paths/~1api~1v1~1admin~1users").isMissingNode()).isTrue();
        assertThat(publicSpec.at("/paths/~1api~1v1~1me~1applications").isMissingNode()).isTrue();
        assertThat(publicSpec.at("/paths/~1api~1v1~1me~1password").isMissingNode()).isTrue();

        var site = tree(get("/v3/api-docs/site", null));
        assertThat(site.at("/paths/~1api~1v1~1content~1feed/get/x-audience").asText()).isEqualTo("open-api");
        assertThat(site.at("/paths/~1api~1v1~1me~1applications/get/x-url-access").asText()).isEqualTo("WEB_USER");
        assertThat(site.at("/paths/~1api~1v1~1me~1password/put/x-url-access").asText()).isEqualTo("WEB_USER");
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
            @Autowired OrderPersistencePort orders, @Autowired TransactionTemplate transactions) throws Exception {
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
        var items = List.of(Map.of("skuId", sku, "quantity", 1));
        JsonNode quote = data(json("POST", "/api/v1/commerce/orders/quote", buyer, Map.of("items", items))).get(0);
        var totals = List.of(Map.of("merchantId", shop, "totalAmount", quote.path("totalAmount").asText(),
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
        var conflict = checkout(buyer, Map.of("items", List.of(Map.of("skuId", sku, "quantity", 2)), "confirmedTotals", totals));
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
        assertThat(issued.statusCode()).as("OAuth token response: " + issued.body()).isEqualTo(200);
        return tree(issued);
    }

    private static Map<String, String> parseQuery(String rawQuery) {
        Map<String, String> result = new HashMap<>();
        if (rawQuery == null || rawQuery.isEmpty()) return result;
        for (String pair : rawQuery.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                result.put(
                        URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8),
                        URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
            }
        }
        return result;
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
