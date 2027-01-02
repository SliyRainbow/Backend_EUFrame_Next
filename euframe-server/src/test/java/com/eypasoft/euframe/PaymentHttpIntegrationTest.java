package com.eypasoft.euframe;

import com.eypasoft.euframe.testsupport.PaymentTestKeys;
import com.eypasoft.euframe.user.identity.application.AuthService;

import com.eypasoft.euframe.testsupport.PostgresTestImage;
import com.eypasoft.euframe.testsupport.MiddlewareImages;

import com.eypasoft.euframe.commerce.payment.domain.EpaySigner;
import com.eypasoft.euframe.system.service.SysConfigService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/** Actual HTTP, authentication, JDK gateway client, transactions and PostgreSQL; no payment-service mocks. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.import=", "spring.profiles.active=dev",
        "app.security.cookie-secure=false",
        "jwt.secret=0123456789abcdef0123456789abcdef", "jwt.issuer=euframe", "jwt.audience=euframe-web",
        "app.security.configuration-master-key=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
        "spring.data.redis.username=", "spring.data.redis.password="
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class PaymentHttpIntegrationTest {
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(PostgresTestImage.NAME);
    private static final GenericContainer<?> REDIS = new GenericContainer<>(MiddlewareImages.REDIS).withExposedPorts(6379);
    private static final RabbitMQContainer RABBIT = new RabbitMQContainer(MiddlewareImages.RABBITMQ)
            .withExposedPorts(5672, 15672, 61613);
    private static final String KEY = PaymentTestKeys.PLATFORM_PRIVATE;
    private static final ObjectMapper JSON = JsonMapper.builder().build();
    private static final Map<String, GatewayOrder> GATEWAY_ORDERS = new ConcurrentHashMap<>();
    private static HttpServer gateway;

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry properties) throws Exception {
        POSTGRES.start();
        REDIS.start();
        RABBIT.start();
        var stomp = RABBIT.execInContainer("rabbitmq-plugins", "enable", "rabbitmq_stomp");
        assertThat(stomp.getExitCode()).as("rabbitmq-plugins enable rabbitmq_stomp: %s", stomp.getStderr()).isZero();
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("spring.data.redis.host", REDIS::getHost);
        properties.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        properties.add("spring.rabbitmq.host", RABBIT::getHost);
        properties.add("spring.rabbitmq.port", RABBIT::getAmqpPort);
        properties.add("spring.rabbitmq.username", RABBIT::getAdminUsername);
        properties.add("spring.rabbitmq.password", RABBIT::getAdminPassword);
        properties.add("stomp.relay.host", RABBIT::getHost);
        properties.add("stomp.relay.port", () -> RABBIT.getMappedPort(61613));
        properties.add("stomp.relay.login", RABBIT::getAdminUsername);
        properties.add("stomp.relay.passcode", RABBIT::getAdminPassword);
        gateway = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        gateway.createContext("/api/pay/query", exchange -> {
            var query = queryParams(URI.create("http://fixture/?" + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            assertThat(EpaySigner.verifyMessage(query, PaymentTestKeys.MERCHANT_PUBLIC)).isTrue();
            var order = GATEWAY_ORDERS.get(query.get("out_trade_no"));
            Map<String, Object> response = new LinkedHashMap<>();
            response.put("code", order == null ? -1 : 0);
            if (order != null) {
                response.put("pid", "1000");
                response.put("out_trade_no", query.get("out_trade_no"));
                response.put("trade_no", "T-" + query.get("out_trade_no"));
                response.put("money", order.amount());
                response.put("status", order.paid() ? "1" : "0");
                response.put("param", null);
                response.put("payurl", null);
            }
            response.put("timestamp", Long.toString(java.time.Instant.now().getEpochSecond()));
            response.put("sign_type", "RSA");
            Map<String, String> signed = new LinkedHashMap<>();
            response.forEach((key, value) -> signed.put(key, value == null ? null : value.toString()));
            response.put("sign", EpaySigner.sign(signed, KEY));
            byte[] bytes = JSON.writeValueAsBytes(response);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (var out = exchange.getResponseBody()) { out.write(bytes); }
        });
        gateway.start();
    }

    @AfterAll
    static void stopGateway() {
        if (gateway != null) gateway.stop(0);
    }

    @LocalServerPort int port;
    private final SysConfigService settings;
    private final AuthService auth;
    private final JdbcTemplate jdbc;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @Autowired
    PaymentHttpIntegrationTest(SysConfigService settings, JdbcTemplate jdbc, AuthService auth) {
        this.auth = auth;
        this.settings = settings;
        this.jdbc = jdbc;
    }

    @Test
    void onlineChannelsAreExplicitAndSignedBeforeRedirectingToTheProvider() throws Exception {
        Session buyer = login("channelprobe");
        configureGateway();
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/commerce/payments/channels"))
                .header("Cookie", buyer.cookie()).GET().build();
        var available = http.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(available.body()).contains("ALIPAY", "WECHAT").doesNotContain("PrivateKey", "PublicKey", "gateway");
        assertThat(post("/api/v1/commerce/payments/recharges", buyer.cookie(), "{\"amount\":\"0.10\"}").statusCode()).isEqualTo(400);
        for (String channel : java.util.List.of("ALIPAY", "WECHAT")) {
            var created = createdData(post("/api/v1/commerce/payments/recharges", buyer.cookie(),
                    "{\"amount\":\"0.10\",\"channel\":\"" + channel + "\"}"));
            JsonNode payment = created.path("payment");
            assertThat(created.has("payUrl")).isFalse();
            assertThat(URI.create(payment.path("action").asText()).getPath()).isEqualTo("/api/pay/submit");
            assertThat(payment.path("method").asText()).isEqualTo("POST");
            Map<String, String> params = new LinkedHashMap<>();
            payment.path("fields").properties().forEach(entry -> params.put(entry.getKey(), entry.getValue().asText()));
            assertThat(params).containsEntry("type", channel.equals("ALIPAY") ? "alipay" : "wxpay");
            assertThat(EpaySigner.verifyMessage(params, PaymentTestKeys.MERCHANT_PUBLIC)).isTrue();
            params.put("type", "tampered");
            assertThat(EpaySigner.verifyMessage(params, PaymentTestKeys.MERCHANT_PUBLIC)).isFalse();
        }
    }

    @Test
    void rechargeReturnCreditsOnceAndSerializesTheBuyerContract() throws Exception {
        Session buyer = login("rechargeprobe");
        configureGateway();
        JsonNode initiated = createdData(post("/api/v1/commerce/payments/recharges", buyer.cookie(), "{\"amount\":\"0.10\",\"channel\":\"ALIPAY\"}"));
        String payNo = initiated.path("payNo").asText();
        String syncPath = "/api/v1/commerce/payments/recharges/" + payNo + "/sync";
        GATEWAY_ORDERS.put(payNo, new GatewayOrder("0.10", false));
        JsonNode pending = data(post(syncPath, buyer.cookie(), "{}"));
        assertThat(pending.path("status").asText()).isEqualTo("CREATED");
        assertThat(pending.path("payNo").asText()).isEqualTo(payNo);

        GATEWAY_ORDERS.put(payNo, new GatewayOrder("0.10", true));
        JsonNode paid = data(post(syncPath, buyer.cookie(), "{}"));
        assertThat(paid.path("status").asText()).isEqualTo("PAID");
        assertThat(paid.path("amount").asText()).isEqualTo("0.10");
        assertThat(paid.hasNonNull("paidAt")).isTrue();
        assertThat(paid.has("rawNotify")).isFalse();
        assertThat(paid.has("userId")).isFalse();
        assertThat(data(post(syncPath, buyer.cookie(), "{}")).path("status").asText()).isEqualTo("PAID");
        assertThat(notifyPaid(payNo, "0.10").body()).isEqualTo("success");
        assertThat(jdbc.queryForObject("SELECT balance FROM ledger.user_wallet WHERE user_id = ?",
                java.math.BigDecimal.class, buyer.id())).isEqualByComparingTo("0.10");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ledger.wallet_entry WHERE business_key = ?",
                Integer.class, payNo)).isEqualTo(1);
        String additional = repeatAdditionalNotification(payNo);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM commerce.additional_recharge_receipt WHERE channel_trade_no=?",
                Integer.class, additional)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT balance FROM ledger.user_wallet WHERE user_id=?", java.math.BigDecimal.class, buyer.id()))
                .isEqualByComparingTo("0.10");
        assertThat(jdbc.queryForObject("SELECT jsonb_exists(raw_notify, 'param') AND raw_notify->'param' = 'null'::jsonb"
                + " FROM commerce.wallet_recharge WHERE pay_no = ?", Boolean.class, payNo)).isTrue();
    }

    @Test
    void orderReturnQueriesTheGatewayAndCommitsPaymentInsteadOfTrustingTheReturnUrl() throws Exception {
        Session buyer = login("orderpayprobe");
        configureGateway();
        Long merchantId = jdbc.queryForObject("INSERT INTO commerce.merchant(owner_user_id, display_name)"
                + " VALUES (?, 'Payment test shop') RETURNING id", Long.class, buyer.id());
        Long orderId = jdbc.queryForObject("INSERT INTO commerce.shop_order(order_no, buyer_user_id, merchant_id, total_amount)"
                + " VALUES ('payment-http-order', ?, ?, 0.10) RETURNING id", Long.class, buyer.id(), merchantId);
        jdbc.update("INSERT INTO commerce.order_line(order_id, product_title, sku_name, unit_price_amount, quantity, line_total_amount)"
                + " VALUES (?, 'Payment test item', 'Default', 0.10, 1, 0.10)", orderId);
        String orderPath = "/api/v1/commerce/orders/" + orderId;
        var detailResponse = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + orderPath))
                .header("Cookie", buyer.cookie()).GET().build(), HttpResponse.BodyHandlers.ofString());
        var orderDetail = data(detailResponse).path("order");
        assertThat(orderDetail.hasNonNull("createdAt")).isTrue();
        assertThat(orderDetail.path("merchantName").asText()).isEqualTo("Payment test shop");
        JsonNode payment = data(post(orderPath + "/pay", buyer.cookie(),
                "{\"method\":\"CASH\",\"channel\":\"ALIPAY\"}")).path("payment");
        String payNo = payment.path("fields").path("out_trade_no").asText();

        // An unknown gateway order is a query error, not an unpaid result or a successful payment.
        assertThat(post(orderPath + "/payment/sync", buyer.cookie(), "{}").statusCode()).isEqualTo(502);
        assertThat(jdbc.queryForObject("SELECT status FROM commerce.shop_order WHERE id = ?", String.class, orderId))
                .isEqualTo("PENDING_PAYMENT");
        GATEWAY_ORDERS.put(payNo, new GatewayOrder("0.10", true));
        assertThat(data(post(orderPath + "/payment/sync", buyer.cookie(), "{}")).path("status").asText()).isEqualTo("PAID");
        assertThat(notifyPaid(payNo, "0.10").body()).isEqualTo("success");
        assertThat(data(post(orderPath + "/payment/sync", buyer.cookie(), "{}")).path("status").asText()).isEqualTo("PAID");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM commerce.order_event WHERE order_id = ? AND to_status = 'PAID'",
                Integer.class, orderId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM commerce.payment_attempt WHERE pay_no = ?", String.class, payNo))
                .isEqualTo("PAID");
        String additional = repeatAdditionalNotification(payNo);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM commerce.additional_payment_receipt WHERE channel_trade_no=?",
                Integer.class, additional)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM commerce.order_event WHERE order_id=? AND position(? in note)>0",
                Integer.class, orderId, additional)).isEqualTo(1);
    }

    private String repeatAdditionalNotification(String payNo) throws Exception {
        var callback = paidNotification(payNo, "0.10");
        String tradeNo = "extra-" + payNo;
        callback.put("trade_no", tradeNo);
        callback.put("sign", EpaySigner.sign(callback, KEY));
        assertThat(notify(callback, "POST").body()).isEqualTo("success");
        assertThat(notify(callback, "GET").body()).isEqualTo("success");
        return tradeNo;
    }

    @Test
    void notificationCreditsBeforeReturnAndSyncRejectsAnotherAccount() throws Exception {
        Session buyer = login("notifyprobe");
        Session other = login("otherpayprobe");
        configureGateway();
        String payNo = createdData(post("/api/v1/commerce/payments/recharges", buyer.cookie(), "{\"amount\":\"0.10\",\"channel\":\"ALIPAY\"}"))
                .path("payNo").asText();
        String path = "/api/v1/commerce/payments/recharges/" + payNo + "/sync";
        assertThat(post(path, other.cookie(), "{}").statusCode()).isEqualTo(404);
        assertThat(notifyPaid(payNo, "0.01").body()).isEqualTo("fail");
        assertThat(jdbc.queryForObject("SELECT balance FROM ledger.user_wallet WHERE user_id = ?",
                java.math.BigDecimal.class, buyer.id())).isEqualByComparingTo("0.00");
        assertThat(notifyPaid(payNo, "0.10").body()).isEqualTo("success");
        assertThat(data(post(path, buyer.cookie(), "{}")).path("status").asText()).isEqualTo("PAID");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ledger.wallet_entry WHERE business_key = ?",
                Integer.class, payNo)).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"GET", "POST"})
    void gatewayNotificationRequiresValidSignatureAndCreditsOnlyOnce(String method) throws Exception {
        Session buyer = login("callback" + method.toLowerCase(java.util.Locale.ROOT));
        configureGateway();
        String payNo = createdData(post("/api/v1/commerce/payments/recharges", buyer.cookie(), "{\"amount\":\"0.10\",\"channel\":\"ALIPAY\"}"))
                .path("payNo").asText();
        Map<String, String> params = paidNotification(payNo, "0.10");
        String signature = params.put("sign", "0".repeat(32));

        var rejected = notify(params, method);
        assertThat(rejected.statusCode()).isEqualTo(200);
        assertThat(rejected.body()).isEqualTo("fail");
        assertThat(jdbc.queryForObject("SELECT balance FROM ledger.user_wallet WHERE user_id = ?",
                java.math.BigDecimal.class, buyer.id())).isEqualByComparingTo("0.00");

        params.put("sign", signature);
        for (int delivery = 0; delivery < 2; delivery++) {
            var accepted = notify(params, method);
            assertThat(accepted.statusCode()).isEqualTo(200);
            assertThat(accepted.body()).isEqualTo("success");
        }
        assertThat(jdbc.queryForObject("SELECT balance FROM ledger.user_wallet WHERE user_id = ?",
                java.math.BigDecimal.class, buyer.id())).isEqualByComparingTo("0.10");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ledger.wallet_entry WHERE business_key = ?",
                Integer.class, payNo)).isEqualTo(1);
    }

    private void configureGateway() {
        settings.saveConfig("mall_payment", "Payment test", Map.of("epayEnabled", true, "epayAlipayEnabled", true, "epayWechatEnabled", true,
                "epayGateway", "http://127.0.0.1:" + gateway.getAddress().getPort(), "epayPid", "1000",
                "epayMerchantPrivateKey", PaymentTestKeys.MERCHANT_PRIVATE,
                "epayPlatformPublicKey", PaymentTestKeys.PLATFORM_PUBLIC), null);
        settings.saveConfig("site_basic", "Site", Map.of("siteUrl", "http://localhost:" + port), null);
    }

    @Test
    void importedAndNativePurchasesShareNormalPrivateQueriesWithoutCreditingAgain() throws Exception {
        Session buyer = login("purchaseowner");
        Session other = login("purchaseother");
        jdbc.update("INSERT INTO system.data_import_batch(id,source_system,source_sha256,plan_sha256,summary)"
                + " VALUES('purchase-fixture','fixture:purchase',repeat('a',64),repeat('b',64),'{}')");
        jdbc.update("""
                INSERT INTO identity.content_access_pass_purchase(purchase_no,user_id,plan_name,max_rating,
                payment_method,pass_change,age_attested,idempotency_key,import_batch_id)
                VALUES('redeemed-pass',?,'Permanent pass','ADULT','REDEMPTION','UNKNOWN',NULL,'imported-pass','purchase-fixture')
                """, buyer.id());
        jdbc.update("""
                INSERT INTO commerce.wallet_recharge(pay_no,user_id,amount,status,channel,paid_at,import_batch_id)
                VALUES('refunded-recharge',?,12.34,'REFUNDED','EPAY_WECHAT',now(),'purchase-fixture'),
                      ('paid-recharge',?,5.00,'PAID','EPAY',now(),NULL)
                """, buyer.id(), buyer.id());
        String passes = "/api/v1/me/pass/purchases";
        String recharges = "/api/v1/commerce/payments/recharges";
        var passPage = data(get(passes, buyer.cookie()));
        assertThat(passPage.path("totalElements").asInt()).isEqualTo(1);
        assertThat(passPage.path("content").get(0).path("paymentMethod").asText()).isEqualTo("REDEMPTION");
        assertThat(passPage.path("content").get(0).has("ageAttested")).isFalse();
        assertThat(data(get(recharges, buyer.cookie())).path("totalElements").asInt()).isEqualTo(2);
        assertThat(data(get(passes + "?userId=" + buyer.id(), other.cookie())).path("totalElements").asInt()).isZero();
        assertThat(data(get(recharges + "?userId=" + buyer.id(), other.cookie())).path("totalElements").asInt()).isZero();
        assertThat(get(passes, "").statusCode()).isEqualTo(401);
        assertThat(get(recharges, "").statusCode()).isEqualTo(401);
        assertThat(get(recharges + "?size=61", buyer.cookie()).statusCode()).isEqualTo(400);
        assertThat(data(post(recharges + "/refunded-recharge/sync", buyer.cookie(), "{}")).path("status").asText()).isEqualTo("REFUNDED");
        assertThat(jdbc.queryForObject("SELECT balance FROM ledger.user_wallet WHERE user_id=?",
                java.math.BigDecimal.class, buyer.id())).isEqualByComparingTo("0");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM identity.content_access_pass WHERE user_id=?",
                Integer.class, buyer.id())).isZero();
    }

    @Test
    void onlyVerifiedNotificationsCanCreditWithoutAnyBuyerReturnOrSync() throws Exception {
        Session buyer = login("notifysecurity");
        configureGateway();
        var initiated = post("/api/v1/commerce/payments/recharges", buyer.cookie(),
                "{\"amount\":\"0.10\",\"channel\":\"ALIPAY\"}");
        assertThat(initiated.headers().firstValue("Cache-Control")).contains("no-store");
        String payNo = createdData(initiated).path("payNo").asText();
        for (String field : java.util.List.of("money", "out_trade_no", "trade_no", "pid", "trade_status", "timestamp")) {
            Map<String, String> tampered = paidNotification(payNo, "0.10");
            tampered.put(field, field.equals("money") ? "999.00" : "tampered");
            assertThat(notify(tampered, "GET").body()).as(field).isEqualTo("fail");
        }
        var merchantSigned = paidNotification(payNo, "0.10");
        merchantSigned.put("sign", EpaySigner.sign(merchantSigned, PaymentTestKeys.MERCHANT_PRIVATE));
        assertThat(notify(merchantSigned, "POST").body()).isEqualTo("fail");
        String duplicated = paidNotification(payNo, "0.10").entrySet().stream()
                .map(entry -> entry.getKey() + "=" + URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&")) + "&money=999.00";
        var duplicateRequest = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/commerce/payments/epay/notify"))
                .header("Content-Type", "application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(duplicated)).build();
        assertThat(http.send(duplicateRequest, HttpResponse.BodyHandlers.ofString()).body()).isEqualTo("fail");
        for (String field : java.util.List.of("pid", "money", "trade_no", "timestamp")) {
            Map<String, String> malformed = paidNotification(payNo, "0.10");
            malformed.put(field, switch (field) {
                case "pid" -> "1001";
                case "money" -> "1e-1";
                case "trade_no" -> "' OR 1=1 --";
                default -> Long.toString(java.time.Instant.now().minusSeconds(600).getEpochSecond());
            });
            malformed.put("sign", EpaySigner.sign(malformed, KEY));
            assertThat(notify(malformed, "POST").body()).as(field).isEqualTo("fail");
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ledger.wallet_entry WHERE business_key=?", Integer.class, payNo)).isZero();
        assertThat(jdbc.queryForObject("SELECT status FROM commerce.wallet_recharge WHERE pay_no=?", String.class, payNo)).isEqualTo("CREATED");
        var valid = paidNotification(payNo, "0.10");
        valid.put("extension", "><script>alert(1)</script>&opaque=value");
        valid.put("sign", EpaySigner.sign(valid, KEY));
        assertThat(notify(valid, "GET").body()).isEqualTo("success");
        assertThat(notify(paidNotification(payNo, "0.01"), "GET").body()).isEqualTo("fail");
        assertThat(jdbc.queryForObject("SELECT status FROM commerce.wallet_recharge WHERE pay_no=?", String.class, payNo)).isEqualTo("PAID");
        assertThat(jdbc.queryForObject("SELECT raw_notify->>'trade_status' FROM commerce.wallet_recharge WHERE pay_no=?", String.class, payNo))
                .isEqualTo("TRADE_SUCCESS");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ledger.wallet_entry WHERE business_key=?", Integer.class, payNo)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT balance FROM ledger.user_wallet WHERE user_id=?", java.math.BigDecimal.class, buyer.id()))
                .isEqualByComparingTo("0.10");
    }

    @Test
    void concurrentNotificationsAndBuyerSyncCreditExactlyOnce() throws Exception {
        Session buyer = login("notifyrace");
        configureGateway();
        String payNo = createdData(post("/api/v1/commerce/payments/recharges", buyer.cookie(),
                "{\"amount\":\"0.10\",\"channel\":\"ALIPAY\"}")).path("payNo").asText();
        GATEWAY_ORDERS.put(payNo, new GatewayOrder("0.10", true));
        var start = new java.util.concurrent.CountDownLatch(1);
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var tasks = new java.util.ArrayList<java.util.concurrent.Future<HttpResponse<String>>>();
            for (int i = 0; i < 12; i++) {
                final boolean sync = i % 3 == 0;
                tasks.add(executor.submit(() -> {
                    start.await();
                    return sync ? post("/api/v1/commerce/payments/recharges/" + payNo + "/sync", buyer.cookie(), "{}")
                            : notify(paidNotification(payNo, "0.10"), "POST");
                }));
            }
            start.countDown();
            for (int i = 0; i < tasks.size(); i++) {
                var response = tasks.get(i).get(30, java.util.concurrent.TimeUnit.SECONDS);
                if (i % 3 == 0) assertThat(data(response).path("status").asText()).isEqualTo("PAID");
                else {
                    assertThat(response.statusCode()).isEqualTo(200);
                    assertThat(response.body()).isEqualTo("success");
                }
            }
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ledger.wallet_entry WHERE business_key=?", Integer.class, payNo)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT balance FROM ledger.user_wallet WHERE user_id=?", java.math.BigDecimal.class, buyer.id()))
                .isEqualByComparingTo("0.10");
        assertThat(jdbc.queryForObject("SELECT status FROM commerce.wallet_recharge WHERE pay_no=?", String.class, payNo)).isEqualTo("PAID");
    }

    private HttpResponse<String> get(String path, String cookie) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(20));
        if (!cookie.isEmpty()) request.header("Cookie", cookie);
        return http.send(request.GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private Session login(String username) throws Exception {
        var registration = new com.eypasoft.euframe.user.identity.adapter.in.web.dto.RegisterRequest();
        registration.setUsername(username);
        registration.setEmail(username + "@example.test");
        registration.setPassword("Password1234");
        auth.register(registration.toCommand());
        var response = post("/api/v1/auth/login", "", JSON.writeValueAsString(Map.of("account", username, "password", "Password1234")));
        long userId = data(response).path("id").asLong();
        String cookie = response.headers().allValues("set-cookie").stream().map(value -> value.split(";", 2)[0])
                .collect(Collectors.joining("; "));
        assertThat(userId).isPositive();
        return new Session(userId, cookie);
    }

    private HttpResponse<String> notifyPaid(String payNo, String amount) throws Exception {
        return notify(paidNotification(payNo, amount), "GET");
    }

    @Test
    void mobileLaunchTicketServesSingleUseEscapedAutoSubmitFormAndValidatesReturnTarget() throws Exception {
        Session buyer = login("mobilelaunchprobe");
        settings.saveConfig("mall_payment", "Payment launch test", Map.of(
                "epayEnabled", true, "epayAlipayEnabled", true, "epayWechatEnabled", true,
                "epayGateway", "https://pay.example.com", "epayPid", "1000",
                "epayMerchantPrivateKey", PaymentTestKeys.MERCHANT_PRIVATE,
                "epayPlatformPublicKey", PaymentTestKeys.PLATFORM_PUBLIC), null);
        settings.saveConfig("site_basic", "Site", Map.of("siteUrl", "http://127.0.0.1:" + port), null);

        try {
            // Invalid returnTarget schemes are strictly rejected
            assertThat(post("/api/v1/commerce/payments/recharges", buyer.cookie(),
                    "{\"amount\":\"1.00\",\"channel\":\"ALIPAY\",\"returnTarget\":\"https://evil.example.com/steal\"}").statusCode())
                    .isEqualTo(400);

            // Wallet recharge with allowlisted mobile returnTarget
            JsonNode recharge = createdData(post("/api/v1/commerce/payments/recharges", buyer.cookie(),
                    "{\"amount\":\"1.00\",\"channel\":\"ALIPAY\",\"returnTarget\":\"eypa://payment/return\"}"));
            String rechargePayNo = recharge.path("payNo").asText();
            assertThat(recharge.path("payment").path("fields").path("return_url").asText())
                    .isEqualTo("eypa://payment/return?payNo=" + rechargePayNo);
            String rechargeLaunchUrl = recharge.path("launchUrl").asText();
            assertThat(rechargeLaunchUrl).startsWith("http://127.0.0.1:" + port + "/api/v1/commerce/payments/launch/");

            // Unauthenticated system browser GET redeems ticket once
            var launchHtml = http.send(HttpRequest.newBuilder(URI.create(rechargeLaunchUrl)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(launchHtml.statusCode()).isEqualTo(200);
            assertThat(launchHtml.headers().firstValue("Cache-Control")).hasValue("no-store");
            assertThat(launchHtml.headers().firstValue("Referrer-Policy")).hasValue("no-referrer");
            assertThat(launchHtml.headers().firstValue("Content-Type").orElse("")).contains("text/html");
            assertThat(launchHtml.body())
                    .contains("action=\"https://pay.example.com/api/pay/submit\"")
                    .contains("value=\"" + rechargePayNo + "\"")
                    .contains("value=\"eypa://payment/return?payNo=" + rechargePayNo + "\"")
                    .contains("document.getElementById('epay-launch-form').submit();");

            // Replay of the same ticket returns 410 Gone
            var replay = http.send(HttpRequest.newBuilder(URI.create(rechargeLaunchUrl)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(replay.statusCode()).isEqualTo(410);
            assertThat(replay.headers().firstValue("Cache-Control")).hasValue("no-store");
            assertThat(replay.headers().firstValue("Referrer-Policy")).hasValue("no-referrer");

            // CASH mall order with allowlisted dev returnTarget
            Long merchantId = jdbc.queryForObject("INSERT INTO commerce.merchant(owner_user_id, display_name)"
                    + " VALUES (?, 'Mobile launch shop') RETURNING id", Long.class, buyer.id());
            Long orderId = jdbc.queryForObject("INSERT INTO commerce.shop_order(order_no, buyer_user_id, merchant_id, total_amount)"
                    + " VALUES ('mobile-launch-order', ?, ?, 2.50) RETURNING id", Long.class, buyer.id(), merchantId);
            jdbc.update("INSERT INTO commerce.order_line(order_id, product_title, sku_name, unit_price_amount, quantity, line_total_amount)"
                    + " VALUES (?, 'Badge <A&B>', 'Default', 2.50, 1, 2.50)", orderId);

            JsonNode orderPay = data(post("/api/v1/commerce/orders/" + orderId + "/pay", buyer.cookie(),
                    "{\"method\":\"CASH\",\"channel\":\"WECHAT\",\"returnTarget\":\"eypa-dev://payment/return\"}"));
            assertThat(orderPay.path("payment").path("fields").path("return_url").asText())
                    .isEqualTo("eypa-dev://payment/return?orderId=" + orderId);
            String orderLaunchUrl = orderPay.path("launchUrl").asText();
            assertThat(orderLaunchUrl).startsWith("http://127.0.0.1:" + port + "/api/v1/commerce/payments/launch/");

            var orderHtml = http.send(HttpRequest.newBuilder(URI.create(orderLaunchUrl)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(orderHtml.statusCode()).isEqualTo(200);
            assertThat(orderHtml.body()).contains("value=\"Badge &lt;A&amp;B&gt;\"");
            assertThat(http.send(HttpRequest.newBuilder(URI.create(orderLaunchUrl)).GET().build(),
                    HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(410);
        } finally {
            configureGateway();
        }
    }

    private static Map<String, String> paidNotification(String payNo, String amount) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("pid", "1000");
        params.put("out_trade_no", payNo);
        params.put("trade_no", "T-" + payNo);
        params.put("money", amount);
        params.put("trade_status", "TRADE_SUCCESS");
        params.put("timestamp", Long.toString(java.time.Instant.now().getEpochSecond()));
        params.put("sign_type", "RSA");
        params.put("sign", EpaySigner.sign(params, KEY));
        params.put("sign_type", "RSA");
        return params;
    }

    /** Gateway callbacks carry neither login cookies nor the browser-only CSRF header. */
    private HttpResponse<String> notify(Map<String, String> params, String method) throws Exception {
        String query = params.entrySet().stream().map(entry -> entry.getKey() + "="
                + URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8)).collect(Collectors.joining("&"));
        String endpoint = "http://127.0.0.1:" + port + "/api/commerce/payments/epay/notify";
        var request = HttpRequest.newBuilder().timeout(Duration.ofSeconds(20));
        if ("POST".equals(method)) {
            request.uri(URI.create(endpoint)).header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(query));
        } else {
            request.uri(URI.create(endpoint + "?" + query)).GET();
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(String path, String cookie, String body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(20))
                .header("Content-Type", "application/json").header("X-EUFrame-CSRF", "1");
        if (!cookie.isEmpty()) request.header("Cookie", cookie);
        return http.send(request.POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private static JsonNode createdData(HttpResponse<String> response) throws Exception {
        return data(response, 201);
    }

    private static JsonNode data(HttpResponse<String> response) throws Exception {
        return data(response, 200);
    }

    private static JsonNode data(HttpResponse<String> response, int expectedStatus) throws Exception {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(expectedStatus);
        JsonNode body = JSON.readTree(response.body());
        assertThat(body.has("data")).as(response.body()).isTrue();
        return body.path("data");
    }

    private static Map<String, String> queryParams(URI uri) {
        Map<String, String> params = new LinkedHashMap<>();
        for (String pair : uri.getRawQuery().split("&")) {
            String[] parts = pair.split("=", 2);
            params.put(parts[0], URLDecoder.decode(parts[1], StandardCharsets.UTF_8));
        }
        return params;
    }

    private record GatewayOrder(String amount, boolean paid) { }
    private record Session(long id, String cookie) { }
}
