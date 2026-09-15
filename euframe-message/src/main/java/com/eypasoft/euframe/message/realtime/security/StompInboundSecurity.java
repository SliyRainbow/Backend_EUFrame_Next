package com.eypasoft.euframe.message.realtime.security;

import com.eypasoft.euframe.common.utils.JwtUtil;
import com.eypasoft.euframe.common.utils.RateLimiter;
import com.eypasoft.euframe.message.danmaku.application.VideoEpisodeAccessGuard;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.stereotype.Component;

import java.security.Principal;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * STOMP 入站安全策略（B33）：CONNECT 鉴权、SUBSCRIBE 目的地白名单、SEND 鉴权与限流。
 *
 * <p>从 WebSocketConfig 拆出——配置类只负责端点注册、broker relay 与拦截器装配；
 * 本类是全部入站规则的唯一归属，可直接单测（不再需要经由配置类或反射）。</p>
 *
 * <p>拒绝语义：返回 null 即丢弃该帧。CONNECT 不拒绝（允许匿名连接，弹幕/看剧
 * 统计对游客开放），但匿名者拿不到 Principal，后续 SUBSCRIBE/SEND 的鉴权自然拦截。</p>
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

    private static final Pattern VIDEO_EPISODE_TOPIC =
            Pattern.compile("^/topic/video-episode\\.(stats\\.)?(\\d+)$");
    private static final Pattern VIDEO_EPISODE_SEND =
            Pattern.compile("^/app/video-episode\\.send\\.(\\d+)$");

    private final JwtUtil jwtUtil;
    private final IdentityAccountDirectory accounts;
    private final RateLimiter rateLimiter;
    private final Optional<VideoEpisodeAccessGuard> videoEpisodeAccessGuard;

    public StompInboundSecurity(
            JwtUtil jwtUtil,
            IdentityAccountDirectory accounts,
            RateLimiter rateLimiter,
            Optional<VideoEpisodeAccessGuard> videoEpisodeAccessGuard
    ) {
        this.jwtUtil = jwtUtil;
        this.accounts = accounts;
        this.rateLimiter = rateLimiter;
        this.videoEpisodeAccessGuard = videoEpisodeAccessGuard;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null) return message;

        if (StompCommand.CONNECT.equals(accessor.getCommand())) {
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
     * CONNECT 鉴权：Authorization 头的短期 WS 票据验签一次（B8/B35 契约），
     * 通过后写入 Principal（name = userId）与 session attributes（user-id/user-role）。
     * 未登录允许连接——弹幕订阅/看剧统计对游客开放，敏感操作在 SUBSCRIBE/SEND 层拦截。
     */
    void handleConnect(StompHeaderAccessor accessor) {
        String authHeader = accessor.getFirstNativeHeader("Authorization");
        if (authHeader != null && authHeader.startsWith("Bearer ")) {
            String jwt = authHeader.substring(7);
            try {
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
                        Map<String, Object> attrs = accessor.getSessionAttributes();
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

        // 游客设备 ID 落到 session attributes：CONNECT 帧的 nativeHeaders
        // 不会自动转发到后续帧，SUBSCRIBE / DISCONNECT 都从 attributes 取。
        String deviceId = accessor.getFirstNativeHeader("x-device-id");
        if (deviceId != null && !deviceId.isBlank()) {
            Map<String, Object> attrs = accessor.getSessionAttributes();
            if (attrs != null) {
                attrs.put("device-id", deviceId);
            }
        }
    }

    /**
     * SUBSCRIBE 鉴权（默认开放，敏感前缀收口）：
     * 1. /user/** 必须已登录——user-queue 背后是私信/回执流；
     * 2. /topic/admin/** 必须 ADMIN 或 EDITOR；
     * 3. /topic/video-episode.{episodeId} 走 VideoEpisodeAccessGuard（分级门禁）；
     * 4. 其余 destination 沿用放行（公开看剧统计等）。
     */
    boolean authorizeSubscribe(StompHeaderAccessor accessor) {
        String dest = accessor.getDestination();
        if (dest == null || dest.isBlank()) return true;

        Principal principal = accessor.getUser();
        Map<String, Object> attrs = accessor.getSessionAttributes();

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
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
