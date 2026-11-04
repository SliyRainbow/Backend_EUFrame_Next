package com.eypasoft.euframe;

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
        "app.security.cookie-secure=false", "app.content.media-upload.malware-scan.mode=disabled",
        "jwt.secret=0123456789abcdef0123456789abcdef", "jwt.issuer=euframe", "jwt.audience=euframe-web",
        "app.security.configuration-master-key=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
        "spring.data.redis.username=", "spring.data.redis.password="
})
@DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
class SessionHttpIntegrationTest {
    protected static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");
    private static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);
    private static final RabbitMQContainer RABBIT = new RabbitMQContainer("rabbitmq:4.1-management-alpine")
            .withPluginsEnabled("rabbitmq_stomp").withExposedPorts(5672, 15672, 61613);

    @DynamicPropertySource
    static void services(DynamicPropertyRegistry properties) {
        POSTGRES.start();
        REDIS.start();
        RABBIT.start();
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
    }

    @LocalServerPort int port;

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
    void twoApplicationInstancesRoutePrivateSubscriptionsAndObserveRevocation(
            @Autowired org.springframework.core.env.Environment environment,
            @Autowired org.springframework.messaging.simp.SimpMessagingTemplate firstNode) throws Exception {
        var args = new java.util.ArrayList<String>();
        args.add("--server.port=0");
        for (String property : java.util.List.of("spring.config.import", "spring.profiles.active",
                "app.security.cookie-secure", "app.content.media-upload.malware-scan.mode", "jwt.secret", "jwt.issuer", "jwt.audience",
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
