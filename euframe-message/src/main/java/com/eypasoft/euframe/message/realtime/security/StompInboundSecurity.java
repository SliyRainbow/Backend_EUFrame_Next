package com.eypasoft.euframe.message.realtime.security;

import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.security.JwtUtil;
import com.eypasoft.euframe.security.RateLimiter;
import com.eypasoft.euframe.content.api.danmaku.VideoEpisodeAccessGuard;
import com.eypasoft.euframe.user.api.AccessSessionVerifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.stereotype.Component;

import java.security.Principal;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * STOMP 入站认证、目的地校验及消息发送限流。
 *
 * <p>允许匿名连接以支持公开弹幕和在看统计；敏感订阅和发送操作分别校验身份与权限。
 * 被拒绝的帧返回 null，不进入业务处理。</p>
 */
@Component
public class StompInboundSecurity implements ChannelInterceptor {

    private static final Logger log = LoggerFactory.getLogger(StompInboundSecurity.class);

    /** 弹幕发送三级限流：单用户突发/单用户每分钟/单房间突发。 */
    static final int DANMAKU_USER_BURST_LIMIT = 8;
    static final int DANMAKU_USER_BURST_SECONDS = 10;
    static final int DANMAKU_USER_MINUTE_LIMIT = 60;
    static final int DANMAKU_USER_MINUTE_SECONDS = 60;
    static final int DANMAKU_ROOM_BURST_LIMIT = 30;
    static final int DANMAKU_ROOM_BURST_SECONDS = 10;

    /** 用户队列异常断线后的兜底回收时间（毫秒），与前端重连窗口匹配。 */
    static final String USER_QUEUE_EXPIRES_MS = "600000";
    private static final Set<String> DM_USER_DESTINATIONS = Set.of(
            "/user/exchange/amq.direct/messages", "/user/exchange/amq.direct/read",
            "/user/exchange/amq.direct/read-bulk");
    private static final Set<String> GENERAL_USER_DESTINATIONS = Set.of(
            "/user/exchange/amq.direct/notifications", "/user/exchange/amq.direct/errors");
    private static final Set<String> ADMIN_DESTINATIONS = Set.of("/topic/admin.reports");
    private static final Set<String> CHAT_DESTINATIONS = Set.of("/app/private-message", "/app/ack");

    private static final Pattern VIDEO_EPISODE_TOPIC =
            Pattern.compile("^/topic/video-episode\\.(stats\\.)?(\\d+)$");
    private static final Pattern VIDEO_EPISODE_SEND =
            Pattern.compile("^/app/video-episode\\.send\\.(\\d+)$");

    private final JwtUtil jwtUtil;
    private final AccessSessionVerifier sessions;
    private final RealtimeSessionRegistry registry;
    private final RateLimiter rateLimiter;
    private final Optional<VideoEpisodeAccessGuard> videoEpisodeAccessGuard;
    private final RuntimeSettingsProvider runtimeSettings;

    public StompInboundSecurity(
            JwtUtil jwtUtil,
            AccessSessionVerifier sessions,
            RealtimeSessionRegistry registry,
            RateLimiter rateLimiter,
            Optional<VideoEpisodeAccessGuard> videoEpisodeAccessGuard
    ) {
        this(jwtUtil, sessions, registry, rateLimiter, videoEpisodeAccessGuard, RuntimeSettingsProvider.DEFAULTS);
    }

    @Autowired
    public StompInboundSecurity(
            JwtUtil jwtUtil,
            AccessSessionVerifier sessions,
            RealtimeSessionRegistry registry,
            RateLimiter rateLimiter,
            Optional<VideoEpisodeAccessGuard> videoEpisodeAccessGuard,
            RuntimeSettingsProvider runtimeSettings
    ) {
        this.jwtUtil = jwtUtil;
        this.sessions = sessions;
        this.registry = registry;
        this.rateLimiter = rateLimiter;
        this.videoEpisodeAccessGuard = videoEpisodeAccessGuard;
        this.runtimeSettings = runtimeSettings == null ? RuntimeSettingsProvider.DEFAULTS : runtimeSettings;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null) return message;

        if (accessor.getCommand() == StompCommand.CONNECT || accessor.getCommand() == StompCommand.STOMP) {
            handleConnect(accessor);
            return message;
        }

        if (StompCommand.SUBSCRIBE.equals(accessor.getCommand())) {
            if (!authorizeSubscribe(accessor)) return null;
            configureEphemeralUserQueue(accessor);
        }

        if (StompCommand.SEND.equals(accessor.getCommand()) && !authorizeSend(accessor)) {
            return null;
        }

        return message;
    }

    /**
     * CONNECT 鉴权：Authorization 头的短期 WS 票据验签一次，
     * 通过后写入 Principal（name = userId）与 session attributes（user-id/user-role）。
     * 未登录允许连接——弹幕订阅/看剧统计对游客开放，敏感操作在 SUBSCRIBE/SEND 层拦截。
     */
    void handleConnect(StompHeaderAccessor accessor) {
        // The HTTP handshake may carry a principal. Only an explicitly verified WS ticket
        // may establish the identity used by the application protocol.
        accessor.setUser(null);
        String authHeader = accessor.getFirstNativeHeader("Authorization");
        if (authHeader != null && authHeader.startsWith("Bearer ")) {
            String jwt = authHeader.substring(7);
            try {
                JwtUtil.VerifiedToken ticket = jwtUtil.verifyToken(jwt);
                if (!JwtUtil.WEBSOCKET_SCOPE.equals(ticket.scope()) || ticket.sessionId() == null) {
                    log.warn("Reject STOMP CONNECT: token scope is not ws");
                } else {
                    Long userId = ticket.userId();
                    var user = userId == null ? null : sessions.authenticate(userId, ticket.sessionId(), ticket.tokenVersion()).orElse(null);
                    if (user != null) {
                        final String userIdStr = String.valueOf(user.getId());
                        final String role = user.getRole() != null ? user.getRole() : "USER";
                        accessor.setUser(() -> userIdStr);
                        Map<String, Object> attrs = accessor.getSessionAttributes();
                        if (attrs != null) {
                            attrs.put("user-id", user.getId());
                            attrs.put("user-role", role);
                            attrs.put("native-client", user.isNativeClient());
                            attrs.put("auth-session-id", ticket.sessionId());
                            attrs.put("token-version", ticket.tokenVersion());
                        }
                    }
                }
            } catch (Exception e) {
                log.warn("Reject STOMP CONNECT: invalid or expired WS ticket");
            }
        }

        // A client presenting credentials must reconnect with a fresh ticket if verification fails.
        if (authHeader != null && accessor.getUser() == null) throw new MessageDeliveryException("WebSocket authentication failed");

        // 游客设备 ID 落到 session attributes：CONNECT 帧的 nativeHeaders
        // 不会自动转发到后续帧，SUBSCRIBE / DISCONNECT 都从 attributes 取。
        String deviceId = accessor.getFirstNativeHeader("x-device-id");
        if (deviceId != null) {
            String trimmedDeviceId = deviceId.trim();
            if (!trimmedDeviceId.isEmpty() && trimmedDeviceId.length() <= 64
                    && trimmedDeviceId.matches("^[A-Za-z0-9:_-]+$")) {
                Map<String, Object> attrs = accessor.getSessionAttributes();
                if (attrs != null) {
                    attrs.put("device-id", trimmedDeviceId);
                }
            }
        }
        Map<String, Object> attributes = accessor.getSessionAttributes();
        boolean authenticated = accessor.getUser() != null && attributes != null;
        registry.register(accessor.getSessionId(), authenticated ? (Long) attributes.get("user-id") : null,
                authenticated ? (Long) attributes.get("auth-session-id") : null,
                authenticated ? (Long) attributes.get("token-version") : null);
    }

    /**
     * 仅放行业务明确使用的目的地。禁止通配符和原始 broker 路径，防止
     * 经 /exchange/amq.topic 等别名绕过剧集门禁与用户队列隔离。
     */
    boolean authorizeSubscribe(StompHeaderAccessor accessor) {
        String dest = accessor.getDestination();
        if (dest == null || dest.isBlank()) return false;

        Principal principal = accessor.getUser();
        Map<String, Object> attrs = accessor.getSessionAttributes();
        if (principal != null && !isCurrentSession(accessor)) return false;

        String role = attrs != null ? (String) attrs.get("user-role") : null;
        if (RuntimeSettingsProvider.MaintenanceSettings.of(runtimeSettings).enabled()
                && (principal == null || !"ADMIN".equalsIgnoreCase(role))) {
            return false;
        }

        if (DM_USER_DESTINATIONS.contains(dest)) {
            if (principal == null) {
                log.warn("Reject SUBSCRIBE {}: missing principal (anon user)", dest);
                return false;
            }
            return RuntimeSettingsProvider.FeatureModules.of(runtimeSettings).messages();
        }

        if (GENERAL_USER_DESTINATIONS.contains(dest)) {
            if (principal == null) {
                log.warn("Reject SUBSCRIBE {}: missing principal (anon user)", dest);
                return false;
            }
            return true;
        }

        if (ADMIN_DESTINATIONS.contains(dest)) {
            if (principal == null || Boolean.TRUE.equals(attrs.get("native-client"))
                    || (!"ADMIN".equalsIgnoreCase(role) && !"EDITOR".equalsIgnoreCase(role))) {
                log.warn("Reject SUBSCRIBE {}: not admin (role={})", dest, role);
                return false;
            }
            return true;
        }

        Matcher episode = VIDEO_EPISODE_TOPIC.matcher(dest);
        if (episode.matches()) {
            if (!RuntimeSettingsProvider.FeatureModules.of(runtimeSettings).video()) return false;
            if (principal == null && !runtimeSettings.allowGuestBrowse()) return false;
            Long episodeId = safeParseLong(episode.group(2));
            if (episodeId == null) return false;
            Long uid = principal != null && principal.getName() != null
                    ? safeParseLong(principal.getName()) : null;
            if (videoEpisodeAccessGuard.isEmpty() || !videoEpisodeAccessGuard.get().canAccess(uid, episodeId)) {
                log.warn("Reject SUBSCRIBE {}: VideoEpisodeAccessGuard denied uid={} episode={}", dest, uid, episodeId);
                return false;
            }
            return true;
        }

        return false;
    }

    /**
     * RabbitMQ STOMP 按订阅头决定 user-queue 生命周期。私信队列只属于当前
     * WebSocket 会话，服务端强制覆盖为临时队列（durable=false / auto-delete /
     * exclusive / x-expires），不依赖前端自觉——否则旧客户端或恶意客户端
     * 每次重连都会留下永不回收的持久队列。
     */
    void configureEphemeralUserQueue(StompHeaderAccessor accessor) {
        String destination = accessor.getDestination();
        if (destination == null || !destination.startsWith("/user/")) return;

        accessor.setNativeHeader("durable", "false");
        accessor.setNativeHeader("auto-delete", "true");
        accessor.setNativeHeader("exclusive", "true");
        accessor.setNativeHeader("x-expires", USER_QUEUE_EXPIRES_MS);
    }

    /**
     * SEND 鉴权：弹幕目的地必须登录 + 过分级门禁 + 三级限流（用户突发/
     * 用户每分钟/房间突发）。限流器故障 fail-closed——弹幕不可发，不能变成无限制。
     */
    boolean authorizeSend(StompHeaderAccessor accessor) {
        String dest = accessor.getDestination();
        if (dest == null || dest.isBlank()) return false;

        Principal principal = accessor.getUser();
        Long userId = principal != null ? safeParseLong(principal.getName()) : null;
        if (userId == null) return false;
        if (!isCurrentSession(accessor)) return false;

        Map<String, Object> attrs = accessor.getSessionAttributes();
        String role = attrs != null ? (String) attrs.get("user-role") : null;
        if (RuntimeSettingsProvider.MaintenanceSettings.of(runtimeSettings).enabled()
                && !"ADMIN".equalsIgnoreCase(role)) {
            return false;
        }

        if (CHAT_DESTINATIONS.contains(dest)) {
            if (!RuntimeSettingsProvider.FeatureModules.of(runtimeSettings).messages()) {
                return false;
            }
            try {
                // ACKs are more frequent than messages when a history page is opened.
                boolean acknowledgement = "/app/ack".equals(dest);
                return rateLimiter.tryAcquire("ws:chat:" + (acknowledgement ? "ack:" : "send:") + userId,
                        acknowledgement ? 300 : 60, 60);
            } catch (RuntimeException unavailable) {
                log.error("Chat rate limiter unavailable exceptionType={}", unavailable.getClass().getSimpleName());
                return false;
            }
        }

        Matcher episodeMatcher = VIDEO_EPISODE_SEND.matcher(dest);
        if (!episodeMatcher.matches()) {
            // Broker relay accepts /topic, /queue and /exchange. Clients must never
            // publish there directly; all writes pass through a business handler.
            return false;
        }

        if (!RuntimeSettingsProvider.FeatureModules.of(runtimeSettings).video() || !runtimeSettings.allowDanmaku()) {
            return false;
        }

        Long episodeId = safeParseLong(episodeMatcher.group(1));
        if (episodeId == null) return false;
        if (videoEpisodeAccessGuard.isEmpty() || !videoEpisodeAccessGuard.get().canAccess(userId, episodeId)) {
            log.warn("Reject SEND {}: VideoEpisodeAccessGuard denied uid={} episode={}", dest, userId, episodeId);
            return false;
        }

        try {
            return rateLimiter.tryAcquire("ws:danmaku:user:" + userId + ":burst",
                            DANMAKU_USER_BURST_LIMIT, DANMAKU_USER_BURST_SECONDS)
                    && rateLimiter.tryAcquire("ws:danmaku:user:" + userId + ":minute",
                            DANMAKU_USER_MINUTE_LIMIT, DANMAKU_USER_MINUTE_SECONDS)
                    && rateLimiter.tryAcquire("ws:danmaku:room:episode:" + episodeId + ":burst",
                            DANMAKU_ROOM_BURST_LIMIT, DANMAKU_ROOM_BURST_SECONDS);
        } catch (RuntimeException e) {
            log.error("Reject SEND {}: rate limiter unavailable", dest, e);
            return false;
        }
    }

    private static Long safeParseLong(String value) {
        try {
            long parsed = Long.parseLong(value);
            return parsed > 0 ? parsed : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Recheck long-lived connections on every protected inbound operation. */
    private boolean isCurrentSession(StompHeaderAccessor accessor) {
        Map<String, Object> attributes = accessor.getSessionAttributes();
        if (attributes == null || !(attributes.get("auth-session-id") instanceof Long sessionId)
                || !(attributes.get("token-version") instanceof Long version)) return false;
        Long userId = safeParseLong(accessor.getUser().getName());
        if (userId == null) return false;
        try {
            var account = sessions.authenticate(userId, sessionId, version).orElse(null);
            if (account == null) return false;
            attributes.put("user-role", account.getRole() == null ? "USER" : account.getRole());
            attributes.put("native-client", account.isNativeClient());
            return true;
        } catch (RuntimeException unavailable) {
            log.warn("WebSocket session check unavailable exceptionType={}", unavailable.getClass().getSimpleName());
            return false;
        }
    }
}
