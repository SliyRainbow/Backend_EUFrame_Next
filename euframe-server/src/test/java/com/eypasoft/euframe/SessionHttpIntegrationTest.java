package com.eypasoft.euframe;

import com.eypasoft.euframe.testsupport.PostgresTestImage;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.containers.GenericContainer;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.stream.Collectors;
import static org.assertj.core.api.Assertions.assertThat;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.annotation.DirtiesContext;

/** Full application, fresh migrations and actual HTTP cookies; no authentication mocks. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.import=", "spring.profiles.active=dev",
        "app.security.cookie-secure=false",
        "jwt.secret=0123456789abcdef0123456789abcdef", "jwt.issuer=euframe", "jwt.audience=euframe-web",
        "app.security.configuration-master-key=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
        "spring.data.redis.username=", "spring.data.redis.password="
})
@DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
class SessionHttpIntegrationTest {
    protected static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(PostgresTestImage.NAME);
    private static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);
    private static final RabbitMQContainer RABBIT = new RabbitMQContainer("rabbitmq:4.1-management-alpine")
            .withPluginsEnabled("rabbitmq_stomp").withExposedPorts(5672, 15672, 61613);

    @DynamicPropertySource
    static void services(DynamicPropertyRegistry properties) {
        POSTGRES.start();
        REDIS.start();
        RABBIT.start();
        configureApplicationRedisAcl();
        properties.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        properties.add("spring.datasource.username", POSTGRES::getUsername);
        properties.add("spring.datasource.password", POSTGRES::getPassword);
        properties.add("spring.data.redis.host", REDIS::getHost);
        properties.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        properties.add("spring.data.redis.username", () -> "euframe_app");
        properties.add("spring.data.redis.password", () -> "integration-redis-password");
        properties.add("spring.rabbitmq.host", RABBIT::getHost);
        properties.add("spring.rabbitmq.port", RABBIT::getAmqpPort);
        properties.add("spring.rabbitmq.username", RABBIT::getAdminUsername);
        properties.add("spring.rabbitmq.password", RABBIT::getAdminPassword);
        properties.add("stomp.relay.host", RABBIT::getHost);
        properties.add("stomp.relay.port", () -> RABBIT.getMappedPort(61613));
        properties.add("stomp.relay.login", RABBIT::getAdminUsername);
        properties.add("stomp.relay.passcode", RABBIT::getAdminPassword);
    }

    private static void configureApplicationRedisAcl() {
        var command = new java.util.ArrayList<>(java.util.List.of(
                "redis-cli", "ACL", "SETUSER", "euframe_app", "reset", "on", ">integration-redis-password"));
        command.addAll(java.util.List.of("""
                resetchannels ~euframe:cache:v1:* ~rate-limit:* ~jwt:blacklist:* ~jwt:user-cutoff:*
                ~video:room:* ~session:loc:*
                +@read +@write +@keyspace +@string +@set +@hash +@list +@sortedset
                +@scripting +@transaction +@connection -@dangerous +info
                """.strip().split("\\s+")));
        try {
            for (String permissions : java.util.List.of("redis/socket-presence-permissions.txt", "redis/qq-oauth-permissions.txt")) {
                new org.springframework.core.io.ClassPathResource(permissions)
                        .getContentAsString(java.nio.charset.StandardCharsets.UTF_8).lines()
                        .map(String::strip).filter(line -> !line.isEmpty() && !line.startsWith("#"))
                        .forEach(line -> command.addAll(java.util.List.of(line.split("\\s+"))));
            }
            var result = REDIS.execInContainer(command.toArray(String[]::new));
            assertThat(result.getExitCode()).isZero();
            assertThat(result.getStdout().trim()).isEqualTo("OK");
        } catch (Exception failure) {
            throw new IllegalStateException("Could not configure the disposable application's Redis allowlist", failure);
        }
    }

    @LocalServerPort int port;

    @Test
    void walletHttpKeepsLargeDecimalValuesExact(@Autowired org.springframework.jdbc.core.JdbcTemplate jdbc) throws Exception {
        var mapper = new ObjectMapper();
        var client = HttpClient.newHttpClient();
        post(client, "/api/auth/register", "",
                "{\"username\":\"walletprecision\",\"email\":\"walletprecision@example.test\",\"password\":\"Password1234\"}");
        var login = post(client, "/api/auth/login", "", "{\"account\":\"walletprecision\",\"password\":\"Password1234\"}");
        assertThat(login.statusCode()).isEqualTo(200);
        long id = mapper.readTree(login.body()).path("data").path("id").asLong();
        String exact = "99999999999999999.99";
        jdbc.update("""
                INSERT INTO ledger.user_wallet(user_id, balance, points, version, updated_at)
                VALUES (?, CAST(? AS numeric), 123, 0, now())
                ON CONFLICT(user_id) DO UPDATE SET balance=EXCLUDED.balance, points=EXCLUDED.points
                """, id, exact);
        jdbc.update("""
                INSERT INTO ledger.wallet_entry
                    (user_id, asset_type, amount, balance_before, balance_after, business_type, business_key, created_at)
                VALUES (?, 'BALANCE', CAST(? AS numeric), 0, CAST(? AS numeric), 'TEST', 'wallet-precision', now())
                """, id, exact, exact);
        String token = cookies(login).get("euframe_token");
        var profile = mapper.readTree(get(client, token).body()).path("data");
        assertThat(profile.path("balance").isTextual()).isTrue();
        assertThat(profile.path("balance").asText()).isEqualTo(exact);
        assertThat(profile.path("points").asText()).isEqualTo("123");
        var history = request(client, "/api/users/me/wallet/history?type=BALANCE&page=1&size=20", "euframe_token=" + token);
        assertThat(history.statusCode()).as(history.body()).isEqualTo(200);
        var entry = mapper.readTree(history.body()).path("data").path("content").get(0);
        assertThat(entry.path("amount").isTextual()).isTrue();
        assertThat(entry.path("amount").asText()).isEqualTo(exact);
        assertThat(entry.path("balanceAfter").asText()).isEqualTo(exact);
    }

    @Test
    void mvcRoutesDoNotRenderViews(@Autowired org.springframework.context.ApplicationContext context) {
        var mapping = context.getBean("requestMappingHandlerMapping",
                org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping.class);
        var handlers = mapping.getHandlerMethods().values().stream()
                .filter(handler -> handler.getBeanType().getName().startsWith("com.eypasoft.euframe."))
                .toList();
        assertThat(handlers).isNotEmpty().allSatisfy(handler -> assertThat(
                org.springframework.core.annotation.AnnotatedElementUtils.hasAnnotation(handler.getBeanType(),
                        org.springframework.web.bind.annotation.ResponseBody.class)
                        || handler.hasMethodAnnotation(org.springframework.web.bind.annotation.ResponseBody.class))
                .as("application HTTP routes must write response bodies: %s", handler).isTrue());
        assertThat(context.getBeansOfType(org.springframework.web.servlet.view.xslt.XsltView.class)).isEmpty();
        assertThat(context.getBeansOfType(org.springframework.web.servlet.view.xslt.XsltViewResolver.class)).isEmpty();
    }

    @Test
    void loginRotateLogoutRejectsBothOldAndNewAccessTokens() throws Exception {
        var mapper = new ObjectMapper();
        var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        String probeAccount = "{\"username\":\"sessionprobe\",\"email\":\"sessionprobe@example.test\",\"password\":\"Password1234\"}";
        assertThat(post(client, "/api/auth/register", "", probeAccount).statusCode()).isEqualTo(200);
        var login = post(client, "/api/auth/login", "", "{\"account\":\"sessionprobe\",\"password\":\"Password1234\"}");
        assertThat(login.statusCode()).as(login.body()).isEqualTo(200);
        Map<String, String> first = cookies(login);
        assertThat(first).containsKeys("euframe_token", "euframe_refresh", "euframe_session_hint");
        assertThat(get(client, first.get("euframe_token")).statusCode()).isEqualTo(200);
        var refreshed = post(client, "/api/auth/refresh", "euframe_refresh=" + first.get("euframe_refresh"), "{}");
        assertThat(refreshed.statusCode()).as(refreshed.body()).isEqualTo(200);
        var next = cookies(refreshed);
        assertThat(next.get("euframe_refresh")).isNotEqualTo(first.get("euframe_refresh"));
        assertThat(post(client, "/api/auth/logout", "euframe_refresh=" + next.get("euframe_refresh")
                + "; euframe_token=" + next.get("euframe_token"), "{}").statusCode()).isEqualTo(200);
        assertThat(get(client, first.get("euframe_token")).statusCode()).isEqualTo(401);
        assertThat(get(client, next.get("euframe_token")).statusCode()).isEqualTo(401);
        var rejected = post(client, "/api/auth/refresh", "euframe_refresh=" + next.get("euframe_refresh"), "{}");
        assertThat(rejected.statusCode()).isEqualTo(401);
        assertThat(mapper.readTree(rejected.body()).get("code").asInt()).isEqualTo(40102);
    }

    @Test
    void qqBindingTicketRequiresItsOriginatingBrowserAndIsSingleUse(
            @Autowired org.springframework.data.redis.core.StringRedisTemplate redis,
            @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc,
            @Autowired com.eypasoft.euframe.system.service.SysConfigService settings) throws Exception {
        configureQq(settings);
        var mapper = new ObjectMapper();
        var client = HttpClient.newHttpClient();
        var registration = post(client, "/api/auth/register", "",
                "{\"username\":\"qqbindingprobe\",\"email\":\"qqbinding@example.test\",\"password\":\"Password1234\"}");
        assertThat(registration.statusCode()).isEqualTo(200);
        long userId = mapper.readTree(registration.body()).path("data").path("id").asLong();
        String ticket = "b".repeat(64);
        String browserState = "c".repeat(64);
        String key = "oauth:qq:ticket:" + ticket;
        redis.opsForValue().set(key, browserState + ":qq-binding-fixture", Duration.ofMinutes(10));
        String body = mapper.writeValueAsString(Map.of("ticket", ticket, "account", "qqbindingprobe", "password", "Password1234"));

        for (String cookie : java.util.List.of("", "euframe_qq_state=" + "d".repeat(64))) {
            var rejected = post(client, "/api/auth/qq/bind", cookie, body);
            assertThat(rejected.statusCode()).as(rejected.body()).isEqualTo(400);
            assertThat(cookies(rejected)).doesNotContainKey("euframe_token");
            assertThat(redis.hasKey(key)).isTrue();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM identity.external_account WHERE user_id = ?", Integer.class, userId)).isZero();
        }

        var bound = post(client, "/api/auth/qq/bind", "euframe_qq_state=" + browserState, body);
        assertThat(bound.statusCode()).as(bound.body()).isEqualTo(200);
        assertThat(cookies(bound)).containsKeys("euframe_token", "euframe_refresh");
        assertThat(bound.headers().allValues("Set-Cookie")).anySatisfy(cookie ->
                assertThat(cookie).contains("euframe_qq_state=", "Max-Age=0", "HttpOnly"));
        assertThat(redis.hasKey(key)).isFalse();
        assertThat(jdbc.queryForObject("SELECT provider_user_id FROM identity.external_account WHERE user_id = ?",
                String.class, userId)).isEqualTo("qq-binding-fixture");
        assertThat(post(client, "/api/auth/qq/bind", "euframe_qq_state=" + browserState, body).statusCode()).isEqualTo(400);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM identity.auth_session WHERE user_id = ?", Integer.class, userId)).isEqualTo(1);
    }

    @Test
    void qqLoginHandoffWorksWithRestrictedRedisAndRejectsAnotherBrowser(
            @Autowired org.springframework.data.redis.core.StringRedisTemplate redis,
            @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc,
            @Autowired com.eypasoft.euframe.system.service.SysConfigService settings) throws Exception {
        configureQq(settings);
        var mapper = new ObjectMapper();
        var client = HttpClient.newHttpClient();
        var registration = post(client, "/api/auth/register", "",
                "{\"username\":\"qqhandoffprobe\",\"email\":\"qqhandoff@example.test\",\"password\":\"Password1234\"}");
        assertThat(registration.statusCode()).isEqualTo(200);
        long userId = mapper.readTree(registration.body()).path("data").path("id").asLong();
        String ticket = "e".repeat(64);
        String state = "f".repeat(64);
        String key = "oauth:qq:handoff:" + ticket;
        redis.opsForValue().set(key, state + ":" + userId + ":0", Duration.ofMinutes(2));
        String body = mapper.writeValueAsString(Map.of("ticket", ticket));

        var rejected = post(client, "/api/auth/qq/complete", "euframe_qq_state=" + "a".repeat(64), body);
        assertThat(rejected.statusCode()).as(rejected.body()).isEqualTo(400);
        assertThat(redis.hasKey(key)).isTrue();
        var exchange = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/auth/qq/complete"))
                .timeout(Duration.ofSeconds(15)).header("Content-Type", "application/json").header("X-EUFrame-CSRF", "1")
                .header("Cookie", "euframe_qq_state=" + state).POST(HttpRequest.BodyPublishers.ofString(body)).build();
        var first = client.sendAsync(exchange, HttpResponse.BodyHandlers.ofString());
        var second = client.sendAsync(exchange, HttpResponse.BodyHandlers.ofString());
        var results = java.util.List.of(first.get(20, java.util.concurrent.TimeUnit.SECONDS), second.get(20, java.util.concurrent.TimeUnit.SECONDS));
        assertThat(results).extracting(HttpResponse::statusCode).containsExactlyInAnyOrder(200, 400);
        var completed = results.stream().filter(response -> response.statusCode() == 200).findFirst().orElseThrow();
        assertThat(get(client, cookies(completed).get("euframe_token")).statusCode()).isEqualTo(200);
        assertThat(redis.hasKey(key)).isFalse();
        assertThat(post(client, "/api/auth/qq/complete", "euframe_qq_state=" + state, body).statusCode()).isEqualTo(400);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM identity.auth_session WHERE user_id = ?", Integer.class, userId)).isEqualTo(1);
    }

    private void configureQq(com.eypasoft.euframe.system.service.SysConfigService settings) {
        settings.saveConfig("oauth_config", "QQ integration fixture", Map.of("qqEnabled", true, "qqAppId", "fixture-app",
                "qqAppKey", "fixture-secret", "qqRedirectUri", "http://localhost:" + port + "/api/auth/qq/callback"), null);
    }

    @Test
    void realWebSocketReceivesPrivateMessagesThenStopsAfterLogout(
            @Autowired org.springframework.messaging.simp.SimpMessagingTemplate messages) throws Exception {
        var mapper = new ObjectMapper();
        var client = HttpClient.newHttpClient();
        post(client, "/api/auth/register", "", "{\"username\":\"socketprobe\",\"email\":\"socketprobe@example.test\",\"password\":\"Password1234\"}");
        var recipient = post(client, "/api/auth/register", "",
                "{\"username\":\"recipient\",\"email\":\"recipient@example.test\",\"password\":\"Password1234\"}");
        String recipientId = mapper.readTree(recipient.body()).path("data").path("id").asText();
        var login = post(client, "/api/auth/login", "", "{\"account\":\"socketprobe\",\"password\":\"Password1234\"}");
        var cookie = cookies(login);
        String senderId = mapper.readTree(login.body()).path("data").path("id").asText();
        var ticket = post(client, "/api/auth/ws-ticket", "euframe_token=" + cookie.get("euframe_token"), "{}");
        assertThat(ticket.statusCode()).isEqualTo(200);
        var stomp = new org.springframework.web.socket.messaging.WebSocketStompClient(
                new org.springframework.web.socket.client.standard.StandardWebSocketClient());
        stomp.setMessageConverter(new org.springframework.messaging.converter.MappingJackson2MessageConverter());
        var scheduler = new org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler();
        scheduler.initialize();
        stomp.setTaskScheduler(scheduler);
        var headers = new org.springframework.messaging.simp.stomp.StompHeaders();
        headers.add("Authorization", "Bearer " + mapper.readTree(ticket.body()).path("data").path("ticket").asText());
        var received = new java.util.concurrent.LinkedBlockingQueue<Map<?, ?>>();
        org.springframework.messaging.simp.stomp.StompSession session = null;
        try {
            session = stomp.connectAsync("ws://127.0.0.1:" + port + "/ws/websocket", new org.springframework.web.socket.WebSocketHttpHeaders(), headers,
                    new org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter() {}).get(15, java.util.concurrent.TimeUnit.SECONDS);
            session.setAutoReceipt(true);
            var subscribed = new java.util.concurrent.CompletableFuture<Void>();
            session.subscribe("/user/exchange/amq.direct/messages", new org.springframework.messaging.simp.stomp.StompFrameHandler() {
                @Override public java.lang.reflect.Type getPayloadType(org.springframework.messaging.simp.stomp.StompHeaders frame) { return Map.class; }
                @Override public void handleFrame(org.springframework.messaging.simp.stomp.StompHeaders frame, Object payload) {
                    received.add((Map<?, ?>) payload);
                }
            }).addReceiptTask(() -> subscribed.complete(null));
            subscribed.get(10, java.util.concurrent.TimeUnit.SECONDS);
            session.send("/app/private-message", Map.of("receiverId", recipientId, "content", "socket probe", "clientId", "probe-1"));
            var echo = received.poll(15, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(echo).isNotNull();
            assertThat(echo.get("content")).isEqualTo("socket probe");
            assertThat(echo.get("id")).isInstanceOf(String.class);
            assertThat(post(client, "/api/auth/logout", "euframe_refresh=" + cookie.get("euframe_refresh"), "{}").statusCode()).isEqualTo(200);
            messages.convertAndSendToUser(senderId, "/exchange/amq.direct/messages", Map.of("content", "must not arrive"));
            assertThat(received.poll(800, java.util.concurrent.TimeUnit.MILLISECONDS)).isNull();
        } finally {
            if (session != null && session.isConnected()) session.disconnect();
            stomp.stop();
            scheduler.shutdown();
        }
    }

    /** 真实的 Tomcat 与过滤器链：没登录 401、登录了但没权限 403，都是标准信封，不走容器错误页 */
    @Test
    void visitorsAreAskedToSignInWhileAccountsWithoutTheRoleAreRefused() throws Exception {
        var mapper = new ObjectMapper();
        var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

        var visitor = request(client, "/api/users/me", null);
        assertThat(visitor.statusCode()).isEqualTo(401);
        assertThat(visitor.headers().firstValue("Content-Type").orElse("")).startsWith("application/json");
        var visitorBody = mapper.readTree(visitor.body());
        assertThat(visitorBody.get("code").asInt()).isEqualTo(401);
        assertThat(visitorBody.get("messageKey").asText()).isEqualTo("api.authentication_required");
        assertThat(request(client, "/api/admin/dashboard/stats", null).statusCode()).isEqualTo(401);
        // 访问令牌的 cookie 到期被丢了、刷新令牌还在：让客户端去刷新
        var hinted = request(client, "/api/users/me", "euframe_session_hint=1");
        assertThat(hinted.statusCode()).isEqualTo(401);
        assertThat(mapper.readTree(hinted.body()).get("code").asInt()).isEqualTo(40101);

        String account = "{\"username\":\"roleprobe\",\"email\":\"roleprobe@example.test\",\"password\":\"Password1234\"}";
        assertThat(post(client, "/api/auth/register", "", account).statusCode()).isEqualTo(200);
        var login = post(client, "/api/auth/login", "", "{\"account\":\"roleprobe\",\"password\":\"Password1234\"}");
        var refused = request(client, "/api/admin/dashboard/stats", "euframe_token=" + cookies(login).get("euframe_token"));
        assertThat(refused.statusCode()).isEqualTo(403);
        var refusedBody = mapper.readTree(refused.body());
        assertThat(refusedBody.get("code").asInt()).isEqualTo(403);
        assertThat(refusedBody.get("messageKey").asText()).isEqualTo("api.forbidden");
    }

    /** 找回密码与注册验证码是没登录的人用的：放行到业务层，邮件没配好时如实说「暂不可用」而不是 401/403 */
    @Test
    void accountRecoveryIsOpenToVisitorsAndSaysSoWhenMailIsNotSetUp() throws Exception {
        var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        var code = post(client, "/api/auth/password-reset/email-code", "", "{\"email\":\"nobody@example.test\"}");
        assertThat(code.statusCode()).as(code.body()).isEqualTo(503);
        var reset = post(client, "/api/auth/password-reset", "",
                "{\"email\":\"nobody@example.test\",\"code\":\"123456\",\"password\":\"Password1234\"}");
        assertThat(reset.statusCode()).as(reset.body()).isEqualTo(400);
        // 后台没要求注册验证邮箱时不发注册验证码
        var register = post(client, "/api/auth/register/email-code", "", "{\"email\":\"visitor@example.test\"}");
        assertThat(register.statusCode()).as(register.body()).isEqualTo(400);
    }

    private HttpResponse<String> post(HttpClient client, String path, String cookie, String body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(15))
                .header("Content-Type", "application/json").header("X-EUFrame-CSRF", "1");
        if (!cookie.isEmpty()) request.header("Cookie", cookie);
        return client.send(request.POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void draftEditsAndPublicationRespectBoardGatesAndCurrentMute(
            @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc,
            @Autowired com.eypasoft.euframe.user.identity.application.AuthService auth) throws Exception {
        var registration = new com.eypasoft.euframe.user.identity.adapter.in.web.dto.RegisterRequest();
        registration.setUsername("forumgateprobe");
        registration.setEmail("forumgate@example.test");
        registration.setPassword("Password1234");
        auth.register(registration);
        var client = HttpClient.newHttpClient();
        var mapper = new ObjectMapper();
        var login = post(client, "/api/auth/login", "", "{\"account\":\"forumgateprobe\",\"password\":\"Password1234\"}");
        assertThat(login.statusCode()).as(login.body()).isEqualTo(200);
        String cookie = "euframe_token=" + cookies(login).get("euframe_token");
        long userId = mapper.readTree(login.body()).path("data").path("id").asLong();
        long boardId = jdbc.queryForObject("""
                INSERT INTO forum.board(slug,name,post_access) VALUES ('gate-probe','Gate probe','SIGNIN') RETURNING id
                """, Long.class);
        jdbc.update("INSERT INTO forum.board(slug,name,post_access) VALUES ('staff-gate-probe','Staff gate probe','MODERATOR')");
        var created = post(client, "/api/forum/topics", cookie,
                "{\"board\":\"gate-probe\",\"title\":\"Draft gate probe\",\"content\":\"<p>Draft body</p>\",\"draft\":true}");
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        String topicId = mapper.readTree(created.body()).path("data").path("id").asText();
        var move = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/forum/topics/" + topicId))
                .timeout(Duration.ofSeconds(15)).header("Cookie", cookie).header("Content-Type", "application/json")
                .header("X-EUFrame-CSRF", "1").PUT(HttpRequest.BodyPublishers.ofString("{\"board\":\"staff-gate-probe\"}")).build();
        assertThat(client.send(move, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(403);
        assertThat(jdbc.queryForObject("SELECT board_id FROM forum.topic WHERE id=?", Long.class, Long.parseLong(topicId))).isEqualTo(boardId);
        jdbc.update("UPDATE forum.board SET post_access='VIP' WHERE id=?", boardId);
        assertThat(post(client, "/api/forum/topics/" + topicId + "/publish", cookie, "{}").statusCode()).isEqualTo(403);
        jdbc.update("UPDATE forum.board SET post_access='SIGNIN' WHERE id=?", boardId);
        jdbc.update("INSERT INTO moderation.user_sanction(user_id,issued_by,reason) VALUES (?,?,'integration mute')", userId, userId);
        assertThat(post(client, "/api/forum/topics/" + topicId + "/publish", cookie, "{}").statusCode()).isEqualTo(403);
        jdbc.update("UPDATE moderation.user_sanction SET revoked_at=now(),revoked_by=? WHERE user_id=?", userId, userId);
        var published = post(client, "/api/forum/topics/" + topicId + "/publish", cookie, "{}");
        assertThat(published.statusCode()).as(published.body()).isEqualTo(200);
        assertThat(mapper.readTree(published.body()).path("data").path("status").asText()).isEqualTo("PUBLISHED");
    }

    @Test
    void twoApplicationInstancesRoutePrivateSubscriptionsAndObserveRevocation(
            @Autowired org.springframework.core.env.Environment environment,
            @Autowired org.springframework.messaging.simp.SimpMessagingTemplate firstNode) throws Exception {
        var args = new java.util.ArrayList<String>();
        args.add("--server.port=0");
        for (String property : java.util.List.of("spring.config.import", "spring.profiles.active",
                "app.security.cookie-secure", "jwt.secret", "jwt.issuer", "jwt.audience",
                "app.security.configuration-master-key", "spring.datasource.url", "spring.datasource.username", "spring.datasource.password",
                "spring.data.redis.host", "spring.data.redis.port", "spring.data.redis.username", "spring.data.redis.password",
                "spring.rabbitmq.host", "spring.rabbitmq.port", "spring.rabbitmq.username", "spring.rabbitmq.password",
                "stomp.relay.host", "stomp.relay.port", "stomp.relay.login", "stomp.relay.passcode")) {
            args.add("--" + property + "=" + environment.getProperty(property, ""));
        }
        try (var second = new org.springframework.boot.builder.SpringApplicationBuilder(EuframeApplication.class)
                .run(args.toArray(String[]::new))) {
            int secondPort = ((org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext) second).getWebServer().getPort();
            var mapper = new ObjectMapper();
            var client = HttpClient.newHttpClient();
            post(client, "/api/auth/register", "", "{\"username\":\"twonodeprobe\",\"email\":\"twonode@example.test\",\"password\":\"Password1234\"}");
            var login = post(client, "/api/auth/login", "", "{\"account\":\"twonodeprobe\",\"password\":\"Password1234\"}");
            assertThat(login.statusCode()).as(login.body()).isEqualTo(200);
            var cookie = cookies(login);
            String userId = mapper.readTree(login.body()).path("data").path("id").asText();
            var ticket = post(client, "/api/auth/ws-ticket", "euframe_token=" + cookie.get("euframe_token"), "{}");
            var stomp = new org.springframework.web.socket.messaging.WebSocketStompClient(
                    new org.springframework.web.socket.client.standard.StandardWebSocketClient());
            stomp.setMessageConverter(new org.springframework.messaging.converter.MappingJackson2MessageConverter());
            var scheduler = new org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler();
            scheduler.initialize();
            stomp.setTaskScheduler(scheduler);
            var headers = new org.springframework.messaging.simp.stomp.StompHeaders();
            headers.add("Authorization", "Bearer " + mapper.readTree(ticket.body()).path("data").path("ticket").asText());
            var received = new java.util.concurrent.LinkedBlockingQueue<Map<?, ?>>();
            org.springframework.messaging.simp.stomp.StompSession session = null;
            try {
                session = stomp.connectAsync("ws://127.0.0.1:" + secondPort + "/ws/websocket",
                        new org.springframework.web.socket.WebSocketHttpHeaders(), headers,
                        new org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter() {}).get(15, java.util.concurrent.TimeUnit.SECONDS);
                session.setAutoReceipt(true);
                var subscribed = new java.util.concurrent.CompletableFuture<Void>();
                session.subscribe("/user/exchange/amq.direct/messages", new org.springframework.messaging.simp.stomp.StompFrameHandler() {
                    public java.lang.reflect.Type getPayloadType(org.springframework.messaging.simp.stomp.StompHeaders frame) { return Map.class; }
                    public void handleFrame(org.springframework.messaging.simp.stomp.StompHeaders frame, Object payload) { received.add((Map<?, ?>) payload); }
                }).addReceiptTask(() -> subscribed.complete(null));
                subscribed.get(10, java.util.concurrent.TimeUnit.SECONDS);
                firstNode.convertAndSendToUser(userId, "/exchange/amq.direct/messages", Map.of("content", "cross-instance"));
                var crossNodeMessage = received.poll(15, java.util.concurrent.TimeUnit.SECONDS);
                assertThat(crossNodeMessage).isNotNull();
                assertThat(crossNodeMessage.get("content")).isEqualTo("cross-instance");
                assertThat(post(client, "/api/auth/logout", "euframe_refresh=" + cookie.get("euframe_refresh"), "{}").statusCode()).isEqualTo(200);
                firstNode.convertAndSendToUser(userId, "/exchange/amq.direct/messages", Map.of("content", "revoked"));
                assertThat(received.poll(1, java.util.concurrent.TimeUnit.SECONDS)).isNull();
            } finally {
                if (session != null && session.isConnected()) session.disconnect();
                stomp.stop();
                scheduler.shutdown();
            }
        }
    }

    private HttpResponse<String> request(HttpClient client, String path, String cookie) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(15)).GET();
        if (cookie != null) builder.header("Cookie", cookie);
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(HttpClient client, String token) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/users/me"))
                .timeout(Duration.ofSeconds(15)).header("Cookie", "euframe_token=" + token).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private static Map<String, String> cookies(HttpResponse<?> response) {
        return response.headers().allValues("set-cookie").stream().map(value -> value.substring(0, value.indexOf(';')).split("=", 2))
                .collect(Collectors.toMap(parts -> parts[0], parts -> parts[1]));
    }
}
