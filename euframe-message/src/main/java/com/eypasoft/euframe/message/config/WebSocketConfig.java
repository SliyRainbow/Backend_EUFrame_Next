package com.eypasoft.euframe.message.config;

import com.eypasoft.euframe.common.utils.JwtUtil;
import com.eypasoft.euframe.user.entity.User;
import com.eypasoft.euframe.user.service.IUserService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    private static final Logger log = LoggerFactory.getLogger(WebSocketConfig.class);

    @Value("${stomp.relay.host}") private String relayHost;
    @Value("${stomp.relay.port}") private int relayPort;
    @Value("${stomp.relay.login}") private String relayLogin;
    @Value("${stomp.relay.passcode}") private String relayPasscode;

    /**
     * STOMP 握手白名单。逗号分隔，dev / prod 通过 application.yml 各自配置。
     *
     * 默认值复用 app.security.allowed-origins —— HTTP 接口允许哪些 origin，WebSocket 通常
     * 一致放行；这样按 profile 维护一份 allowed-origins 即可，不必 dev/preview/prod 各写两遍。
     * 如果某天 WS 需要更严格（比如生产 WS 走单独子域名），再单独覆写 ws-allowed-origins。
     */
    @Value("${app.security.ws-allowed-origins:${app.security.allowed-origins:http://localhost:3000,http://127.0.0.1:3000}}")
    private String wsAllowedOriginsRaw;

    @Autowired
    private JwtUtil jwtUtil;
    @Autowired
    private IUserService userService;

    /**
     * 视频订阅准入 SPI，可选。未注入实现时（当前默认）一律放行。
     * 付费视频上线时由 content 模块提供 @Component 实现。
     */
    @Autowired(required = false)
    private VideoAccessGuard videoAccessGuard;

    private static final Pattern VIDEO_TOPIC = Pattern.compile("^/topic/video\\.(stats\\.)?(\\d+)$");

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
        registry.enableStompBrokerRelay("/topic", "/queue")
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
                        // 客户端表现是"订阅静默失败"——攻击者拿不到任何消息。
                        return null;
                    }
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
                String username = jwtUtil.extractUsername(jwt);
                User user = userService.findByUsername(username);
                if (user != null) {
                    final String userIdStr = String.valueOf(user.getId());
                    final String role = user.getRole() != null ? user.getRole() : "USER";
                    accessor.setUser(() -> userIdStr);
                    java.util.Map<String, Object> attrs = accessor.getSessionAttributes();
                    if (attrs != null) {
                        attrs.put("user-id", user.getId());
                        attrs.put("user-role", role);
                    }
                }
            } catch (Exception ignored) {}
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
     * 别人的 /user/queue/messages 私信流——只是 spring 的 user-destination 解析
     * 用 sessionId 兜底，恰好让"别人的私信"没法被静态目的地订阅到，所以"无害"。
     * 但只要业务加一条带具体 userId 的 destination 或者付费视频频道，就立刻成为漏洞。
     *
     * 这里集中收口：
     *   1. /user/** 必须 Principal 不为空（未登录禁止订阅任何 user-queue）
     *   2. /topic/admin/** 必须 ROLE_ADMIN
     *   3. /topic/video.{rid} 和 /topic/video.stats.{rid} 走 VideoAccessGuard SPI（默认放行）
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
            if (!"ADMIN".equalsIgnoreCase(role) && !"SUPER_ADMIN".equalsIgnoreCase(role)) {
                log.warn("Reject SUBSCRIBE {}: not admin (role={})", dest, role);
                return false;
            }
            return true;
        }

        Matcher m = VIDEO_TOPIC.matcher(dest);
        if (m.matches()) {
            // VIDEO_TOPIC group(2) = 数字 rid，正则保证不会抛 NumberFormatException
            Long rid = Long.parseLong(m.group(2));
            Long uid = principal != null && principal.getName() != null
                    ? safeParseLong(principal.getName())
                    : null;
            if (videoAccessGuard != null && !videoAccessGuard.canSubscribe(uid, rid)) {
                log.warn("Reject SUBSCRIBE {}: VideoAccessGuard denied uid={} rid={}", dest, uid, rid);
                return false;
            }
            return true;
        }

        return true;
    }

    private static Long safeParseLong(String s) {
        try { return Long.parseLong(s); } catch (NumberFormatException e) { return null; }
    }
}
