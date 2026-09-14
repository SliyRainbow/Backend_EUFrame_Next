package com.eypasoft.euframe.message.realtime.config;

import com.eypasoft.euframe.message.danmaku.application.VideoEpisodeAccessGuard;
import com.eypasoft.euframe.common.utils.JwtUtil;
import com.eypasoft.euframe.common.utils.RateLimiter;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

import java.security.Principal;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    private static final Logger log = LoggerFactory.getLogger(WebSocketConfig.class);

    private final String relayHost;
    private final int relayPort;
    private final String relayLogin;
    private final String relayPasscode;

    /**
     * STOMP 握手白名单。逗号分隔，dev / prod 通过 application.yml 各自配置。
     *
     * 默认值复用 app.security.allowed-origins —— HTTP 接口允许哪些 origin，WebSocket 通常
     * 一致放行；这样按 profile 维护一份 allowed-origins 即可，不必 dev/preview/prod 各写两遍。
     * 如果某天 WS 需要更严格（比如生产 WS 走单独子域名），再单独覆写 ws-allowed-origins。
     */
    private final String wsAllowedOriginsRaw;
    private final JwtUtil jwtUtil;
    private final IdentityAccountDirectory accounts;
    private final RateLimiter rateLimiter;
    private final Optional<VideoEpisodeAccessGuard> videoEpisodeAccessGuard;

    public WebSocketConfig(
            @Value("${stomp.relay.host}") String relayHost,
            @Value("${stomp.relay.port}") int relayPort,
            @Value("${stomp.relay.login}") String relayLogin,
            @Value("${stomp.relay.passcode}") String relayPasscode,
            @Value("${app.security.ws-allowed-origins:${app.security.allowed-origins:http://localhost:3000,http://127.0.0.1:3000}}") String wsAllowedOriginsRaw,
            JwtUtil jwtUtil,
            IdentityAccountDirectory accounts,
            RateLimiter rateLimiter,
            Optional<VideoEpisodeAccessGuard> videoEpisodeAccessGuard
    ) {
        this.relayHost = relayHost;
        this.relayPort = relayPort;
        this.relayLogin = relayLogin;
        this.relayPasscode = relayPasscode;
        this.wsAllowedOriginsRaw = wsAllowedOriginsRaw;
        this.jwtUtil = jwtUtil;
        this.accounts = accounts;
        this.rateLimiter = rateLimiter;
        this.videoEpisodeAccessGuard = videoEpisodeAccessGuard;
    }

    private static final Pattern VIDEO_EPISODE_TOPIC = Pattern.compile("^/topic/video-episode\\.(stats\\.)?(\\d+)$");
    private static final Pattern VIDEO_EPISODE_SEND = Pattern.compile("^/app/video-episode\\.send\\.(\\d+)$");

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        // 之前 setAllowedOriginPatterns("*") 等于不设防——任何站都能从浏览器发起 SockJS 握手。
        // 现在按白名单收紧；新增域名时改 application.yml 即可，不必动代码。
        String[] origins = java.util.Arrays.stream(wsAllowedOriginsRaw.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toArray(String[]::new);
        registry.addEndpoint("/ws", "/api/ws")
                .setAllowedOriginPatterns(origins)
                .withSockJS();
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.enableStompBrokerRelay("/topic", "/queue", "/exchange")
                .setRelayHost(relayHost).setRelayPort(relayPort)
                .setClientLogin(relayLogin).setClientPasscode(relayPasscode)
                .setSystemLogin(relayLogin).setSystemPasscode(relayPasscode)
                // 启用心跳：每 10 秒收发一次心跳，及时清理过期连接
                .setSystemHeartbeatSendInterval(10000)
                .setSystemHeartbeatReceiveInterval(10000);

        registry.setApplicationDestinationPrefixes("/app");
        registry.setUserDestinationPrefix("/user");
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(new ChannelInterceptor() {
            @Override
            public Message<?> preSend(Message<?> message, MessageChannel channel) {
                StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
                if (accessor == null) return message;

                if (StompCommand.CONNECT.equals(accessor.getCommand())) {
                    handleConnect(accessor);
                    return message;
                }

                if (StompCommand.SUBSCRIBE.equals(accessor.getCommand())) {
                    if (!authorizeSubscribe(accessor)) {
                        // 返回 null 即丢弃该 SUBSCRIBE 帧，broker 不会建立订阅。
                        return null;
                    }
                    configureEphemeralUserQueue(accessor);
                }

                if (StompCommand.SEND.equals(accessor.getCommand()) && !authorizeSend(accessor)) {
                    return null;
                }

                return message;
            }
        });
    }

    private void handleConnect(StompHeaderAccessor accessor) {
        // 鉴权：从 Authorization 头解析 JWT 设置 Principal（name = userId 字符串）
        String authHeader = accessor.getFirstNativeHeader("Authorization");
        if (authHeader != null && authHeader.startsWith("Bearer ")) {
            String jwt = authHeader.substring(7);
            try {
                // 与 HTTP 认证路径一致：验签与声明读取一次解析完成（B8 的同一契约）。
                JwtUtil.VerifiedToken ticket = jwtUtil.verifyToken(jwt);
                if (!JwtUtil.WEBSOCKET_SCOPE.equals(ticket.scope())) {
                    log.warn("Reject STOMP CONNECT: token scope is not ws");
                } else {
                    Long userId = ticket.userId();
                    IdentityAccountView user = userId == null ? null : accounts.findById(userId).orElse(null);
                    if (user != null && user.active() && user.currentTokenVersion() == ticket.tokenVersion()) {
                        final String userIdStr = String.valueOf(user.id());
                        final String role = user.role() != null ? user.role() : "USER";
                        accessor.setUser(() -> userIdStr);
                        java.util.Map<String, Object> attrs = accessor.getSessionAttributes();
                        if (attrs != null) {
                            attrs.put("user-id", user.id());
                            attrs.put("user-role", role);
                        }
                    }
                }
            } catch (Exception e) {
                log.warn("Reject STOMP CONNECT: invalid or expired WS ticket");
            }
        }

        // 把未登录用户的 deviceId 落到 session attributes，让后续 SUBSCRIBE / DISCONNECT
        // 也能取到（CONNECT 帧的 nativeHeaders 不会自动转发到后续帧）。
        String deviceId = accessor.getFirstNativeHeader("x-device-id");
        if (deviceId != null && !deviceId.isBlank()) {
            java.util.Map<String, Object> attrs = accessor.getSessionAttributes();
            if (attrs != null) {
                attrs.put("device-id", deviceId);
            }
        }
    }

    /**
     * SUBSCRIBE 鉴权：默认开放，但对几个高敏感前缀做白名单 / 黑名单校验。
     *
     * 现状（修复前）：任何人 SUBSCRIBE 任意 destination 都会被 broker 接受，包括
     * 别人的 /user/exchange/amq.direct/messages 私信流——只是 spring 的 user-destination 解析
     * 用 sessionId 兜底，恰好让"别人的私信"没法被静态目的地订阅到，所以"无害"。
     * 但只要业务加一条带具体 userId 的 destination 或者付费视频频道，就立刻成为漏洞。
     *
     * 这里集中收口：
     *   1. /user/** 必须 Principal 不为空（未登录禁止订阅任何 user-queue）
     *   2. /topic/admin/** 必须 ROLE_ADMIN
     *   3. /topic/video-episode.{episodeId} 走 VideoEpisodeAccessGuard
     *   4. 其它 destination 不在此次 P0 范围内，沿用原来的"放行"。
     */
    private boolean authorizeSubscribe(StompHeaderAccessor accessor) {
        String dest = accessor.getDestination();
        if (dest == null || dest.isBlank()) return true;

        Principal principal = accessor.getUser();
        java.util.Map<String, Object> attrs = accessor.getSessionAttributes();

        if (dest.startsWith("/user/")) {
            if (principal == null) {
                log.warn("Reject SUBSCRIBE {}: missing principal (anon user)", dest);
                return false;
            }
            return true;
        }

        if (dest.startsWith("/topic/admin")) {
            String role = attrs != null ? (String) attrs.get("user-role") : null;
            if (!"ADMIN".equalsIgnoreCase(role) && !"EDITOR".equalsIgnoreCase(role)) {
                log.warn("Reject SUBSCRIBE {}: not admin (role={})", dest, role);
                return false;
            }
            return true;
        }

        Matcher episode = VIDEO_EPISODE_TOPIC.matcher(dest);
        if (episode.matches()) {
            Long episodeId = Long.parseLong(episode.group(2));
            Long uid = principal != null && principal.getName() != null
                    ? safeParseLong(principal.getName()) : null;
            if (videoEpisodeAccessGuard.isEmpty() || !videoEpisodeAccessGuard.get().canAccess(uid, episodeId)) {
                log.warn("Reject SUBSCRIBE {}: VideoEpisodeAccessGuard denied uid={} episode={}", dest, uid, episodeId);
                return false;
            }
            return true;
        }

        return true;
    }

    /**
     * RabbitMQ STOMP 会根据订阅头决定 user-destination 背后的临时队列生命周期。
     * 私信推送只属于当前 WebSocket 会话，绝不能在断线后留下 durable 队列；否则每次
     * 登录/重连都会永久积累 messages-user*、read-user* 等无人消费队列。
     *
     * 服务端强制覆盖这些头，而不是只依赖前端自觉传递，避免旧客户端或恶意客户端
     * 再次创建持久队列。x-expires 是异常断线时的最后一道回收保险。
     */
    void configureEphemeralUserQueue(StompHeaderAccessor accessor) {
        String destination = accessor.getDestination();
        if (destination == null || !destination.startsWith("/user/")) return;

        accessor.setNativeHeader("durable", "false");
        accessor.setNativeHeader("auto-delete", "true");
        accessor.setNativeHeader("exclusive", "true");
        accessor.setNativeHeader("x-expires", "600000");
    }

    boolean authorizeSend(StompHeaderAccessor accessor) {
        String dest = accessor.getDestination();
        if (dest == null || dest.isBlank()) return true;

        Matcher episodeMatcher = VIDEO_EPISODE_SEND.matcher(dest);
        if (!episodeMatcher.matches()) {
            if (dest.startsWith("/app/video-episode.send.")) {
                log.warn("Reject SEND {}: malformed video destination", dest);
                return false;
            }
            return true;
        }

        Principal principal = accessor.getUser();
        Long userId = principal != null ? safeParseLong(principal.getName()) : null;
        if (userId == null) {
            log.warn("Reject SEND {}: login required", dest);
            return false;
        }

        Long episodeId = Long.parseLong(episodeMatcher.group(1));
        if (videoEpisodeAccessGuard.isEmpty() || !videoEpisodeAccessGuard.get().canAccess(userId, episodeId)) {
            log.warn("Reject SEND {}: VideoEpisodeAccessGuard denied uid={} episode={}", dest, userId, episodeId);
            return false;
        }
        String room = "episode:" + episodeId;

        try {
            return rateLimiter.tryAcquire("ws:danmaku:user:" + userId + ":burst", 8, 10)
                    && rateLimiter.tryAcquire("ws:danmaku:user:" + userId + ":minute", 60, 60)
                    && rateLimiter.tryAcquire("ws:danmaku:room:" + room + ":burst", 30, 10);
        } catch (RuntimeException e) {
            log.error("Reject SEND {}: rate limiter unavailable", dest, e);
            return false;
        }
    }

    private static Long safeParseLong(String s) {
        try { return Long.parseLong(s); } catch (NumberFormatException e) { return null; }
    }
}
