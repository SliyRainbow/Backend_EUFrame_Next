package com.eypasoft.euframe;

import com.eypasoft.euframe.config.WordPressPasswordEncoder;
import com.eypasoft.euframe.security.JwtUtil;
import tools.jackson.databind.json.JsonMapper;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.UnsupportedJwtException;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.tomcat.TomcatWebServer;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.www.DigestAuthenticationFilter;
import org.springframework.web.method.annotation.ModelAttributeMethodProcessor;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Session and authorization checks through the actual HTTP application. */
class SessionHttpIntegrationTest extends ApplicationHttpTestSupport {
    @Test
    void walletHttpKeepsLargeDecimalValuesExact(@Autowired org.springframework.jdbc.core.JdbcTemplate jdbc) throws Exception {
        var mapper = JsonMapper.builder().build();
        var client = HttpClient.newHttpClient();
        var registration = post(client, "/api/v1/auth/register", "",
                "{\"username\":\"walletprecision\",\"email\":\"walletprecision@example.test\",\"password\":\"Password1234\"}");
        assertThat(registration.statusCode()).as(registration.body()).isEqualTo(201);
        var login = post(client, "/api/v1/auth/login", "", "{\"account\":\"walletprecision\",\"password\":\"Password1234\"}");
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
        var history = request(client, "/api/v1/me/wallet/history?type=BALANCE&page=1&size=20", "euframe_token=" + token);
        assertThat(history.statusCode()).as(history.body()).isEqualTo(200);
        var entries = mapper.readTree(history.body()).path("data").path("content");
        assertThat(entries.valueStream().filter(entry -> "wallet-precision".equals(entry.path("businessKey").asText())).toList())
                .singleElement().satisfies(entry -> {
                    assertThat(entry.path("amount").isTextual()).isTrue();
                    assertThat(entry.path("amount").asText()).isEqualTo(exact);
                    assertThat(entry.path("balanceAfter").asText()).isEqualTo(exact);
                });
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
    void usesServletMvcOnTomcat(@Autowired ServletWebServerApplicationContext context) {
        assertThat(context.getWebServer()).isInstanceOf(TomcatWebServer.class);
        assertThat(context.getBean("requestMappingHandlerAdapter")).isInstanceOf(RequestMappingHandlerAdapter.class);
    }

    @Test
    void applicationRoutesDoNotBindModelProperties(@Autowired ServletWebServerApplicationContext context) {
        var mapping = context.getBean("requestMappingHandlerMapping", RequestMappingHandlerMapping.class);
        var adapter = context.getBean("requestMappingHandlerAdapter", RequestMappingHandlerAdapter.class);
        var resolvers = adapter.getArgumentResolvers();
        assertThat(resolvers).isNotEmpty();
        var handlers = mapping.getHandlerMethods().values().stream()
                .filter(handler -> handler.getBeanType().getName().startsWith("com.eypasoft.euframe.")).toList();
        assertThat(handlers).isNotEmpty();
        for (var handler : handlers) {
            for (var parameter : handler.getMethodParameters()) {
                var selected = resolvers.stream().filter(resolver -> resolver.supportsParameter(parameter)).findFirst();
                assertThat(selected).as("MVC resolver for %s", parameter).isPresent();
                assertThat(selected.get()).as("binding for %s", parameter).isNotInstanceOf(ModelAttributeMethodProcessor.class);
            }
        }
    }

    @Test
    void usesOnlyApplicationSecurityChain(@Autowired ServletWebServerApplicationContext context) {
        var chains = context.getBeansOfType(SecurityFilterChain.class);
        assertThat(chains).containsOnlyKeys("filterChain");
        assertThat(chains.get("filterChain").getFilters()).noneMatch(DigestAuthenticationFilter.class::isInstance);
        assertThat(context.getBean(PasswordEncoder.class)).isInstanceOf(WordPressPasswordEncoder.class);
    }

    @Test
    void rejectsCompressedAndEncryptedTokens(@Autowired JwtUtil tokens) {
        assertThat(tokens.verifyToken(tokens.generateToken(42L, 1L)).userId()).isEqualTo(42L);
        var key = Keys.hmacShaKeyFor("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));
        for (String parameter : List.of("zip", "calg")) {
            String token = Jwts.builder().header().add(parameter, "DEF").and().issuer("euframe")
                    .audience().add("euframe-web").and().claim("userId", 42L).signWith(key).compact();
            assertThatThrownBy(() -> tokens.verifyToken(token))
                    .isInstanceOf(UnsupportedJwtException.class).hasMessage("Compressed tokens are not supported");
        }
        assertThatThrownBy(() -> tokens.verifyToken("e30.e30.e30.e30.e30")).isInstanceOf(JwtException.class);
    }

    @Test
    void loginRotateLogoutRejectsBothOldAndNewAccessTokens() throws Exception {
        var mapper = JsonMapper.builder().build();
        var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        String probeAccount = "{\"username\":\"sessionprobe\",\"email\":\"sessionprobe@example.test\",\"password\":\"Password1234\"}";
        assertThat(post(client, "/api/v1/auth/register", "", probeAccount).statusCode()).isEqualTo(201);
        var login = post(client, "/api/v1/auth/login", "", "{\"account\":\"sessionprobe\",\"password\":\"Password1234\"}");
        assertThat(login.statusCode()).as(login.body()).isEqualTo(200);
        Map<String, String> first = cookies(login);
        assertThat(first).containsKeys("euframe_token", "euframe_refresh", "euframe_session_hint");
        assertThat(get(client, first.get("euframe_token")).statusCode()).isEqualTo(200);
        var refreshed = post(client, "/api/v1/auth/refresh", "euframe_refresh=" + first.get("euframe_refresh"), "{}");
        assertThat(refreshed.statusCode()).as(refreshed.body()).isEqualTo(200);
        var next = cookies(refreshed);
        assertThat(next.get("euframe_refresh")).isNotEqualTo(first.get("euframe_refresh"));
        assertThat(post(client, "/api/v1/auth/logout", "euframe_refresh=" + next.get("euframe_refresh")
                + "; euframe_token=" + next.get("euframe_token"), "{}").statusCode()).isEqualTo(204);
        assertThat(get(client, first.get("euframe_token")).statusCode()).isEqualTo(401);
        assertThat(get(client, next.get("euframe_token")).statusCode()).isEqualTo(401);
        var rejected = post(client, "/api/v1/auth/refresh", "euframe_refresh=" + next.get("euframe_refresh"), "{}");
        assertThat(rejected.statusCode()).isEqualTo(401);
        assertThat(mapper.readTree(rejected.body()).get("code").asText()).isEqualTo("auth.refresh_rejected");
    }

    @Test
    void registeredQqCallbackReceivesOnlyTheOriginatingBrowserProof(
            @Autowired com.eypasoft.euframe.system.service.SysConfigService settings) throws Exception {
        configureQq(settings);
        var client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
        var start = request(client, "/api/v1/auth/qq/start", null);
        assertThat(start.statusCode()).isEqualTo(302);
        String redirect = start.headers().firstValue("Location").orElseThrow();
        var target = org.springframework.web.util.UriComponentsBuilder.fromUriString(redirect).build().getQueryParams();
        assertThat(java.net.URLDecoder.decode(target.getFirst("redirect_uri"), java.nio.charset.StandardCharsets.UTF_8))
                .isEqualTo("http://localhost:" + port + "/oauth/qq/callback");
        assertThat(start.headers().allValues("Set-Cookie")).anySatisfy(cookie ->
                assertThat(cookie).contains("euframe_qq_state=", "Path=/oauth/qq/callback", "HttpOnly"));

        var rejected = request(client, "/oauth/qq/callback?code=fixture&state=" + target.getFirst("state"), null);
        assertThat(rejected.statusCode()).isEqualTo(400);
        assertThat(JsonMapper.builder().build().readTree(rejected.body()).path("code").asText()).isEqualTo("api.invalid_request");
        assertThat(cookies(rejected)).doesNotContainKeys("euframe_token", "euframe_refresh");
    }

    @Test
    void qqBindingTicketRequiresItsOriginatingBrowserAndIsSingleUse(
            @Autowired org.springframework.data.redis.core.StringRedisTemplate redis,
            @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc,
            @Autowired com.eypasoft.euframe.system.service.SysConfigService settings) throws Exception {
        configureQq(settings);
        var mapper = JsonMapper.builder().build();
        var client = HttpClient.newHttpClient();
        var registration = post(client, "/api/v1/auth/register", "",
                "{\"username\":\"qqbindingprobe\",\"email\":\"qqbinding@example.test\",\"password\":\"Password1234\"}");
        assertThat(registration.statusCode()).isEqualTo(201);
        long userId = mapper.readTree(registration.body()).path("data").path("id").asLong();
        String ticket = "b".repeat(64);
        String browserState = "c".repeat(64);
        String key = "oauth:qq:ticket:" + ticket;
        redis.opsForValue().set(key, browserState + ":qq-binding-fixture", Duration.ofMinutes(10));
        String body = mapper.writeValueAsString(Map.of("ticket", ticket, "account", "qqbindingprobe", "password", "Password1234"));

        for (String cookie : java.util.List.of("", "euframe_qq_state=" + "d".repeat(64))) {
            var rejected = post(client, "/api/v1/auth/qq/bind", cookie, body);
            assertThat(rejected.statusCode()).as(rejected.body()).isEqualTo(400);
            assertThat(cookies(rejected)).doesNotContainKey("euframe_token");
            assertThat(redis.hasKey(key)).isTrue();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM identity.external_account WHERE user_id = ?", Integer.class, userId)).isZero();
        }

        var bound = post(client, "/api/v1/auth/qq/bind", "euframe_qq_state=" + browserState, body);
        assertThat(bound.statusCode()).as(bound.body()).isEqualTo(200);
        assertThat(cookies(bound)).containsKeys("euframe_token", "euframe_refresh");
        assertThat(bound.headers().allValues("Set-Cookie")).anySatisfy(cookie ->
                assertThat(cookie).contains("euframe_qq_state=", "Max-Age=0", "HttpOnly"));
        assertThat(redis.hasKey(key)).isFalse();
        assertThat(jdbc.queryForObject("SELECT provider_user_id FROM identity.external_account WHERE user_id = ?",
                String.class, userId)).isEqualTo("qq-binding-fixture");
        assertThat(post(client, "/api/v1/auth/qq/bind", "euframe_qq_state=" + browserState, body).statusCode()).isEqualTo(400);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM identity.auth_session WHERE user_id = ?", Integer.class, userId)).isEqualTo(1);
    }

    @Test
    void qqLoginHandoffWorksWithRestrictedRedisAndRejectsAnotherBrowser(
            @Autowired org.springframework.data.redis.core.StringRedisTemplate redis,
            @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc,
            @Autowired com.eypasoft.euframe.system.service.SysConfigService settings) throws Exception {
        configureQq(settings);
        var mapper = JsonMapper.builder().build();
        var client = HttpClient.newHttpClient();
        var registration = post(client, "/api/v1/auth/register", "",
                "{\"username\":\"qqhandoffprobe\",\"email\":\"qqhandoff@example.test\",\"password\":\"Password1234\"}");
        assertThat(registration.statusCode()).isEqualTo(201);
        long userId = mapper.readTree(registration.body()).path("data").path("id").asLong();
        String ticket = "e".repeat(64);
        String state = "f".repeat(64);
        String key = "oauth:qq:handoff:" + ticket;
        redis.opsForValue().set(key, state + ":" + userId + ":0", Duration.ofMinutes(2));
        String body = mapper.writeValueAsString(Map.of("ticket", ticket));

        var rejected = post(client, "/api/v1/auth/qq/complete", "euframe_qq_state=" + "a".repeat(64), body);
        assertThat(rejected.statusCode()).as(rejected.body()).isEqualTo(400);
        assertThat(redis.hasKey(key)).isTrue();
        var exchange = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/auth/qq/complete"))
                .timeout(Duration.ofSeconds(15)).header("Content-Type", "application/json").header("X-EUFrame-CSRF", "1")
                .header("Cookie", "euframe_qq_state=" + state).POST(HttpRequest.BodyPublishers.ofString(body)).build();
        var first = client.sendAsync(exchange, HttpResponse.BodyHandlers.ofString());
        var second = client.sendAsync(exchange, HttpResponse.BodyHandlers.ofString());
        var results = java.util.List.of(first.get(20, java.util.concurrent.TimeUnit.SECONDS), second.get(20, java.util.concurrent.TimeUnit.SECONDS));
        assertThat(results).extracting(HttpResponse::statusCode).containsExactlyInAnyOrder(200, 400);
        var completed = results.stream().filter(response -> response.statusCode() == 200).findFirst().orElseThrow();
        assertThat(get(client, cookies(completed).get("euframe_token")).statusCode()).isEqualTo(200);
        assertThat(redis.hasKey(key)).isFalse();
        assertThat(post(client, "/api/v1/auth/qq/complete", "euframe_qq_state=" + state, body).statusCode()).isEqualTo(400);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM identity.auth_session WHERE user_id = ?", Integer.class, userId)).isEqualTo(1);
    }

    private void configureQq(com.eypasoft.euframe.system.service.SysConfigService settings) {
        settings.saveConfig("oauth_config", "QQ integration fixture", Map.of("qqEnabled", true, "qqAppId", "fixture-app",
                "qqAppKey", "fixture-secret", "qqRedirectUri", "http://localhost:" + port + "/oauth/qq/callback"), null);
    }

    @Test
    void realWebSocketReceivesPrivateMessagesThenStopsAfterLogout(
            @Autowired org.springframework.messaging.simp.SimpMessagingTemplate messages) throws Exception {
        var mapper = JsonMapper.builder().build();
        var client = HttpClient.newHttpClient();
        post(client, "/api/v1/auth/register", "", "{\"username\":\"socketprobe\",\"email\":\"socketprobe@example.test\",\"password\":\"Password1234\"}");
        var recipient = post(client, "/api/v1/auth/register", "",
                "{\"username\":\"recipient\",\"email\":\"recipient@example.test\",\"password\":\"Password1234\"}");
        String recipientId = mapper.readTree(recipient.body()).path("data").path("id").asText();
        var login = post(client, "/api/v1/auth/login", "", "{\"account\":\"socketprobe\",\"password\":\"Password1234\"}");
        var cookie = cookies(login);
        String senderId = mapper.readTree(login.body()).path("data").path("id").asText();
        var ticket = post(client, "/api/v1/auth/socket/ticket", "euframe_token=" + cookie.get("euframe_token"), "{}");
        assertThat(ticket.statusCode()).isEqualTo(200);
        var stomp = new org.springframework.web.socket.messaging.WebSocketStompClient(
                new org.springframework.web.socket.client.standard.StandardWebSocketClient());
        stomp.setMessageConverter(new org.springframework.messaging.converter.JacksonJsonMessageConverter());
        var scheduler = new org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler();
        scheduler.initialize();
        stomp.setTaskScheduler(scheduler);
        var headers = new org.springframework.messaging.simp.stomp.StompHeaders();
        headers.add("Authorization", "Bearer " + mapper.readTree(ticket.body()).path("data").path("ticket").asText());
        var received = new java.util.concurrent.LinkedBlockingQueue<Map<?, ?>>();
        org.springframework.messaging.simp.stomp.StompSession session = null;
        try {
            session = stomp.connectAsync("ws://127.0.0.1:" + port + "/api/ws/websocket", new org.springframework.web.socket.WebSocketHttpHeaders(), headers,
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
            assertThat(post(client, "/api/v1/auth/logout", "euframe_refresh=" + cookie.get("euframe_refresh"), "{}").statusCode()).isEqualTo(204);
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
        var mapper = JsonMapper.builder().build();
        var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

        var visitor = request(client, "/api/v1/me/profile", null);
        assertThat(visitor.statusCode()).isEqualTo(401);
        assertThat(visitor.headers().firstValue("Content-Type").orElse("")).startsWith("application/problem+json");
        var visitorBody = mapper.readTree(visitor.body());
        assertThat(visitorBody.get("status").asInt()).isEqualTo(401);
        assertThat(visitorBody.get("code").asText()).isEqualTo("api.authentication_required");
        assertThat(request(client, "/api/v1/admin/dashboard/stats", null).statusCode()).isEqualTo(401);
        // 访问令牌的 cookie 到期被丢了、刷新令牌还在：让客户端去刷新
        for (String path : java.util.List.of("/api/v1/me/profile", "/api/v1/content/games/links/1",
                "/api/v1/forum/topics/mine", "/api/v1/forum/topics/favorites", "/api/v1/forum/moderation/queue")) {
            var hinted = request(client, path, "euframe_session_hint=1");
            assertThat(hinted.statusCode()).as(path).isEqualTo(401);
            assertThat(mapper.readTree(hinted.body()).get("code").asText()).as(path).isEqualTo("auth.access_expired");
        }

        String account = "{\"username\":\"roleprobe\",\"email\":\"roleprobe@example.test\",\"password\":\"Password1234\"}";
        assertThat(post(client, "/api/v1/auth/register", "", account).statusCode()).isEqualTo(201);
        var login = post(client, "/api/v1/auth/login", "", "{\"account\":\"roleprobe\",\"password\":\"Password1234\"}");
        var refused = request(client, "/api/v1/admin/dashboard/stats", "euframe_token=" + cookies(login).get("euframe_token"));
        assertThat(refused.statusCode()).isEqualTo(403);
        var refusedBody = mapper.readTree(refused.body());
        assertThat(refusedBody.get("status").asInt()).isEqualTo(403);
        assertThat(refusedBody.get("code").asText()).isEqualTo("api.forbidden");
    }

    /** 找回密码与注册验证码是没登录的人用的：放行到业务层，邮件没配好时如实说「暂不可用」而不是 401/403 */
    @Test
    void accountRecoveryIsOpenToVisitorsAndSaysSoWhenMailIsNotSetUp() throws Exception {
        var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        var code = post(client, "/api/v1/auth/password/reset/code", "", "{\"email\":\"nobody@example.test\"}");
        assertThat(code.statusCode()).as(code.body()).isEqualTo(503);
        var reset = post(client, "/api/v1/auth/password/reset", "",
                "{\"email\":\"nobody@example.test\",\"code\":\"123456\",\"password\":\"Password1234\"}");
        assertThat(reset.statusCode()).as(reset.body()).isEqualTo(400);
        // 后台没要求注册验证邮箱时不发注册验证码
        var register = post(client, "/api/v1/auth/register/code", "", "{\"email\":\"visitor@example.test\"}");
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
        auth.register(registration.toCommand());
        var client = HttpClient.newHttpClient();
        var mapper = JsonMapper.builder().build();
        var login = post(client, "/api/v1/auth/login", "", "{\"account\":\"forumgateprobe\",\"password\":\"Password1234\"}");
        assertThat(login.statusCode()).as(login.body()).isEqualTo(200);
        String cookie = "euframe_token=" + cookies(login).get("euframe_token");
        long userId = mapper.readTree(login.body()).path("data").path("id").asLong();
        long boardId = jdbc.queryForObject("""
                INSERT INTO forum.board(slug,name,post_access) VALUES ('gate-probe','Gate probe','SIGNIN') RETURNING id
                """, Long.class);
        jdbc.update("INSERT INTO forum.board(slug,name,post_access) VALUES ('staff-gate-probe','Staff gate probe','MODERATOR')");
        var created = post(client, "/api/v1/forum/topics", cookie,
                "{\"board\":\"gate-probe\",\"title\":\"Draft gate probe\",\"content\":\"<p>Draft body</p>\",\"draft\":true}");
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        String topicId = mapper.readTree(created.body()).path("data").path("id").asText();
        var move = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/forum/topics/" + topicId))
                .timeout(Duration.ofSeconds(15)).header("Cookie", cookie).header("Content-Type", "application/json")
                .header("X-EUFrame-CSRF", "1").PUT(HttpRequest.BodyPublishers.ofString("{\"board\":\"staff-gate-probe\"}")).build();
        assertThat(client.send(move, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(403);
        assertThat(jdbc.queryForObject("SELECT board_id FROM forum.topic WHERE id=?", Long.class, Long.parseLong(topicId))).isEqualTo(boardId);
        jdbc.update("UPDATE forum.board SET post_access='VIP' WHERE id=?", boardId);
        assertThat(post(client, "/api/v1/forum/topics/" + topicId + "/publish", cookie, "{}").statusCode()).isEqualTo(403);
        jdbc.update("UPDATE forum.board SET post_access='SIGNIN' WHERE id=?", boardId);
        jdbc.update("INSERT INTO moderation.user_sanction(user_id,issued_by,reason) VALUES (?,?,'integration mute')", userId, userId);
        assertThat(post(client, "/api/v1/forum/topics/" + topicId + "/publish", cookie, "{}").statusCode()).isEqualTo(403);
        jdbc.update("UPDATE moderation.user_sanction SET revoked_at=now(),revoked_by=? WHERE user_id=?", userId, userId);
        var published = post(client, "/api/v1/forum/topics/" + topicId + "/publish", cookie, "{}");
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
            int secondPort = ((ServletWebServerApplicationContext) second).getWebServer().getPort();
            var mapper = JsonMapper.builder().build();
            var client = HttpClient.newHttpClient();
            post(client, "/api/v1/auth/register", "", "{\"username\":\"twonodeprobe\",\"email\":\"twonode@example.test\",\"password\":\"Password1234\"}");
            var login = post(client, "/api/v1/auth/login", "", "{\"account\":\"twonodeprobe\",\"password\":\"Password1234\"}");
            assertThat(login.statusCode()).as(login.body()).isEqualTo(200);
            var cookie = cookies(login);
            String userId = mapper.readTree(login.body()).path("data").path("id").asText();
            var ticket = post(client, "/api/v1/auth/socket/ticket", "euframe_token=" + cookie.get("euframe_token"), "{}");
            var stomp = new org.springframework.web.socket.messaging.WebSocketStompClient(
                    new org.springframework.web.socket.client.standard.StandardWebSocketClient());
            stomp.setMessageConverter(new org.springframework.messaging.converter.JacksonJsonMessageConverter());
            var scheduler = new org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler();
            scheduler.initialize();
            stomp.setTaskScheduler(scheduler);
            var headers = new org.springframework.messaging.simp.stomp.StompHeaders();
            headers.add("Authorization", "Bearer " + mapper.readTree(ticket.body()).path("data").path("ticket").asText());
            var received = new java.util.concurrent.LinkedBlockingQueue<Map<?, ?>>();
            org.springframework.messaging.simp.stomp.StompSession session = null;
            try {
                session = stomp.connectAsync("ws://127.0.0.1:" + secondPort + "/api/ws/websocket",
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
                assertThat(post(client, "/api/v1/auth/logout", "euframe_refresh=" + cookie.get("euframe_refresh"), "{}").statusCode()).isEqualTo(204);
                firstNode.convertAndSendToUser(userId, "/exchange/amq.direct/messages", Map.of("content", "revoked"));
                assertThat(received.poll(1, java.util.concurrent.TimeUnit.SECONDS)).isNull();
            } finally {
                if (session != null && session.isConnected()) session.disconnect();
                stomp.stop();
                scheduler.shutdown();
            }
        }
    }

    @Test
    void activeSessionsEndpointListsSessionsRevokesSingleAndOtherDevicesAndPreservesPat(
            @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc) throws Exception {
        var mapper = JsonMapper.builder().build();
        var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

        // Unauthenticated requests are rejected with 401.
        assertThat(request(client, "/api/v1/auth/sessions", null).statusCode()).isEqualTo(401);

        assertThat(post(client, "/api/v1/auth/register", "",
                "{\"username\":\"sessmgmt1\",\"email\":\"sessmgmt1@example.test\",\"password\":\"Password1234\"}").statusCode()).isEqualTo(201);
        assertThat(post(client, "/api/v1/auth/register", "",
                "{\"username\":\"sessmgmt2\",\"email\":\"sessmgmt2@example.test\",\"password\":\"Password1234\"}").statusCode()).isEqualTo(201);

        var deviceA = cookies(post(client, "/api/v1/auth/login", "",
                "{\"account\":\"sessmgmt1\",\"password\":\"Password1234\"}"));
        var deviceB = cookies(post(client, "/api/v1/auth/login", "",
                "{\"account\":\"sessmgmt1\",\"password\":\"Password1234\"}"));
        var deviceC = cookies(post(client, "/api/v1/auth/login", "",
                "{\"account\":\"sessmgmt1\",\"password\":\"Password1234\"}"));
        var otherUser = cookies(post(client, "/api/v1/auth/login", "",
                "{\"account\":\"sessmgmt2\",\"password\":\"Password1234\"}"));

        // Issue a personal access token for user 1; it must NOT appear in /api/v1/auth/sessions or be revoked by /others.
        var patResponse = post(client, "/api/v1/me/tokens", "euframe_token=" + deviceA.get("euframe_token"),
                "{\"name\":\"cli-bot\",\"expiresInDays\":30}");
        assertThat(patResponse.statusCode()).as(patResponse.body()).isEqualTo(201);
        String rawPat = mapper.readTree(patResponse.body()).path("data").path("token").asText();

        var listResponse = request(client, "/api/v1/auth/sessions", "euframe_token=" + deviceA.get("euframe_token"));
        assertThat(listResponse.statusCode()).as(listResponse.body()).isEqualTo(200);
        var items = mapper.readTree(listResponse.body()).path("data");
        assertThat(items.size()).isEqualTo(3);

        var currentItems = new java.util.ArrayList<String>();
        var otherItems = new java.util.ArrayList<String>();
        for (var item : items) {
            assertThat(item.path("id").isTextual()).isTrue();
            assertThat(item.path("familyId").isTextual()).isTrue();
            assertThat(item.path("clientChannel").asText()).isEqualTo("WEB");
            assertThat(item.path("issuedAt").asText()).isNotBlank();
            assertThat(item.path("expiresAt").asText()).isNotBlank();
            if (item.path("current").asBoolean()) {
                currentItems.add(item.path("id").asText());
            } else {
                otherItems.add(item.path("id").asText());
            }
        }
        assertThat(currentItems).hasSize(1);
        assertThat(otherItems).hasSize(2);

        // User 2 cannot revoke user 1's session.
        var crossUserDelete = delete(client, "/api/v1/auth/sessions/" + otherItems.getFirst(),
                "euframe_token=" + otherUser.get("euframe_token"));
        assertThat(crossUserDelete.statusCode()).as(crossUserDelete.body()).isEqualTo(404);

        // Revoking one of user 1's other sessions immediately invalidates its access token.
        var singleDelete = delete(client, "/api/v1/auth/sessions/" + otherItems.getFirst(),
                "euframe_token=" + deviceA.get("euframe_token"));
        assertThat(singleDelete.statusCode()).as(singleDelete.body()).isEqualTo(204);

        int bStatus = get(client, deviceB.get("euframe_token")).statusCode();
        int cStatus = get(client, deviceC.get("euframe_token")).statusCode();
        assertThat(List.of(bStatus, cStatus)).containsExactlyInAnyOrder(200, 401);

        // Revoking all other sessions invalidates the remaining other device while keeping deviceA and PAT alive.
        var othersDelete = delete(client, "/api/v1/auth/sessions/others",
                "euframe_token=" + deviceA.get("euframe_token"));
        assertThat(othersDelete.statusCode()).as(othersDelete.body()).isEqualTo(204);

        assertThat(get(client, deviceA.get("euframe_token")).statusCode()).isEqualTo(200);
        assertThat(get(client, deviceB.get("euframe_token")).statusCode()).isEqualTo(401);
        assertThat(get(client, deviceC.get("euframe_token")).statusCode()).isEqualTo(401);

        var patCheck = client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/me/profile"))
                .timeout(Duration.ofSeconds(15))
                .header("Authorization", "Bearer " + rawPat)
                .GET().build(), HttpResponse.BodyHandlers.ofString());
        assertThat(patCheck.statusCode()).as(patCheck.body()).isEqualTo(200);

        var remaining = mapper.readTree(
                request(client, "/api/v1/auth/sessions", "euframe_token=" + deviceA.get("euframe_token")).body()
        ).path("data");
        assertThat(remaining.size()).isEqualTo(1);
        assertThat(remaining.get(0).path("id").asText()).isEqualTo(currentItems.getFirst());
        assertThat(remaining.get(0).path("current").asBoolean()).isTrue();
    }

    @Test
    void stompConnectedAdvertisesMessagesFeatureAndKeepsNotificationsWorkingWhenDisabled(
            @Autowired org.springframework.messaging.simp.SimpMessagingTemplate messages,
            @Autowired com.eypasoft.euframe.system.service.SysConfigService settings) throws Exception {
        var mapper = JsonMapper.builder().build();
        var client = HttpClient.newHttpClient();
        var reg = post(client, "/api/v1/auth/register", "",
                "{\"username\":\"msgmoduleprobe\",\"email\":\"msgmoduleprobe@example.test\",\"password\":\"Password1234\"}");
        assertThat(reg.statusCode()).as(reg.body()).isEqualTo(201);
        var login = post(client, "/api/v1/auth/login", "", "{\"account\":\"msgmoduleprobe\",\"password\":\"Password1234\"}");
        assertThat(login.statusCode()).isEqualTo(200);
        String userId = mapper.readTree(login.body()).path("data").path("id").asText();
        String authCookie = "euframe_token=" + cookies(login).get("euframe_token");

        var stomp = new org.springframework.web.socket.messaging.WebSocketStompClient(
                new org.springframework.web.socket.client.standard.StandardWebSocketClient());
        stomp.setMessageConverter(new org.springframework.messaging.converter.JacksonJsonMessageConverter());
        var scheduler = new org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler();
        scheduler.initialize();
        stomp.setTaskScheduler(scheduler);
        org.springframework.messaging.simp.stomp.StompSession enabledSession = null;
        org.springframework.messaging.simp.stomp.StompSession disabledSession = null;
        try {
            var ticket1 = post(client, "/api/v1/auth/socket/ticket", authCookie, "{}");
            assertThat(ticket1.statusCode()).isEqualTo(200);
            var headers1 = new org.springframework.messaging.simp.stomp.StompHeaders();
            headers1.add("Authorization", "Bearer " + mapper.readTree(ticket1.body()).path("data").path("ticket").asText());
            var enabledConnected = new java.util.concurrent.CompletableFuture<org.springframework.messaging.simp.stomp.StompHeaders>();
            enabledSession = stomp.connectAsync("ws://127.0.0.1:" + port + "/api/ws/websocket",
                    new org.springframework.web.socket.WebSocketHttpHeaders(), headers1,
                    new org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter() {
                        @Override
                        public void afterConnected(org.springframework.messaging.simp.stomp.StompSession session,
                                                   org.springframework.messaging.simp.stomp.StompHeaders connectedHeaders) {
                            enabledConnected.complete(connectedHeaders);
                        }
                    }).get(15, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(enabledConnected.get(5, java.util.concurrent.TimeUnit.SECONDS)
                    .getFirst(com.eypasoft.euframe.message.realtime.security.StompOutboundSecurity.FEATURE_MESSAGES_HEADER))
                    .isEqualTo("true");

            settings.saveConfig("feature_modules", null, Map.of("messages", false), null);

            var dmUnread = request(client, "/api/v1/messages/unread", authCookie);
            assertThat(dmUnread.statusCode()).isEqualTo(403);
            assertThat(mapper.readTree(dmUnread.body()).path("code").asText()).isEqualTo("system.module_disabled");
            assertThat(request(client, "/api/v1/messages/notifications/unread", authCookie).statusCode()).isEqualTo(200);
            assertThat(request(client, "/api/v1/messages/notifications/preferences", authCookie).statusCode()).isEqualTo(200);

            var ticket2 = post(client, "/api/v1/auth/socket/ticket", authCookie, "{}");
            assertThat(ticket2.statusCode()).isEqualTo(200);
            var headers2 = new org.springframework.messaging.simp.stomp.StompHeaders();
            headers2.add("Authorization", "Bearer " + mapper.readTree(ticket2.body()).path("data").path("ticket").asText());
            var disabledConnected = new java.util.concurrent.CompletableFuture<org.springframework.messaging.simp.stomp.StompHeaders>();
            disabledSession = stomp.connectAsync("ws://127.0.0.1:" + port + "/api/ws/websocket",
                    new org.springframework.web.socket.WebSocketHttpHeaders(), headers2,
                    new org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter() {
                        @Override
                        public void afterConnected(org.springframework.messaging.simp.stomp.StompSession session,
                                                   org.springframework.messaging.simp.stomp.StompHeaders connectedHeaders) {
                            disabledConnected.complete(connectedHeaders);
                        }
                    }).get(15, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(disabledConnected.get(5, java.util.concurrent.TimeUnit.SECONDS)
                    .getFirst(com.eypasoft.euframe.message.realtime.security.StompOutboundSecurity.FEATURE_MESSAGES_HEADER))
                    .isEqualTo("false");

            disabledSession.setAutoReceipt(true);
            var notificationsReceived = new java.util.concurrent.LinkedBlockingQueue<Map<?, ?>>();
            var notificationsReady = new java.util.concurrent.CompletableFuture<Void>();
            disabledSession.subscribe("/user/exchange/amq.direct/notifications",
                    new org.springframework.messaging.simp.stomp.StompFrameHandler() {
                        @Override
                        public java.lang.reflect.Type getPayloadType(org.springframework.messaging.simp.stomp.StompHeaders frame) {
                            return Map.class;
                        }

                        @Override
                        public void handleFrame(org.springframework.messaging.simp.stomp.StompHeaders frame, Object payload) {
                            notificationsReceived.add((Map<?, ?>) payload);
                        }
                    }).addReceiptTask(() -> notificationsReady.complete(null));
            notificationsReady.get(10, java.util.concurrent.TimeUnit.SECONDS);

            messages.convertAndSendToUser(userId, "/exchange/amq.direct/notifications", Map.of("title", "live notice"));
            var pushed = notificationsReceived.poll(15, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(pushed).isNotNull();
            assertThat(pushed.get("title")).isEqualTo("live notice");
        } finally {
            settings.saveConfig("feature_modules", null, Map.of("messages", true), null);
            if (enabledSession != null && enabledSession.isConnected()) enabledSession.disconnect();
            if (disabledSession != null && disabledSession.isConnected()) disabledSession.disconnect();
            stomp.stop();
            scheduler.shutdown();
        }
    }

    private HttpResponse<String> delete(HttpClient client, String path, String cookie) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(15))
                .header("X-EUFrame-CSRF", "1")
                .DELETE();
        if (cookie != null && !cookie.isEmpty()) builder.header("Cookie", cookie);
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> request(HttpClient client, String path, String cookie) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(15)).GET();
        if (cookie != null) builder.header("Cookie", cookie);
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(HttpClient client, String token) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/me/profile"))
                .timeout(Duration.ofSeconds(15)).header("Cookie", "euframe_token=" + token).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private static Map<String, String> cookies(HttpResponse<?> response) {
        return response.headers().allValues("set-cookie").stream().map(value -> value.substring(0, value.indexOf(';')).split("=", 2))
                .collect(Collectors.toMap(parts -> parts[0], parts -> parts[1]));
    }
}
