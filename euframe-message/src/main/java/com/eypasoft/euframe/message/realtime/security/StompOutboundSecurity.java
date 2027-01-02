package com.eypasoft.euframe.message.realtime.security;

import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.content.api.danmaku.VideoEpisodeAccessGuard;
import com.eypasoft.euframe.user.api.AccessSessionVerifier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * 出站 STOMP 消息安全守卫：实时校验会话吊销/角色降权与分集访问权限，确保多实例环境下登出与令牌吊销即时生效，
 * 并在 CONNECTED 帧宣告 {@code x-feature-messages} 能力头供客户端按模块开关跳过私信订阅；
 * 仅对分集弹幕房间广播可见性采用短周期单调时钟合并，消除高并发房间内的重复数据库查询风暴。
 */
@Component
public class StompOutboundSecurity implements ChannelInterceptor {
    public static final String FEATURE_MESSAGES_HEADER = "x-feature-messages";
    private static final Pattern EPISODE = Pattern.compile("^/topic/video-episode\\.(?:stats\\.)?([0-9]{1,19})$");
    private static final int MAX_CACHE_ENTRIES = 8192;

    private final RealtimeSessionRegistry registry;
    private final AccessSessionVerifier sessions;
    private final Optional<VideoEpisodeAccessGuard> episodes;
    private final long episodeCacheTtlNanos;
    private final RuntimeSettingsProvider runtimeSettings;
    private final ConcurrentHashMap<EpisodeKey, CachedAccess> episodeCache = new ConcurrentHashMap<>();

    public StompOutboundSecurity(RealtimeSessionRegistry registry, AccessSessionVerifier sessions,
                                 Optional<VideoEpisodeAccessGuard> episodes) {
        this(registry, sessions, episodes, Duration.ZERO, RuntimeSettingsProvider.DEFAULTS);
    }

    public StompOutboundSecurity(RealtimeSessionRegistry registry, AccessSessionVerifier sessions,
                                 Optional<VideoEpisodeAccessGuard> episodes,
                                 Duration episodeCacheTtl) {
        this(registry, sessions, episodes, episodeCacheTtl, RuntimeSettingsProvider.DEFAULTS);
    }

    @Autowired
    public StompOutboundSecurity(RealtimeSessionRegistry registry, AccessSessionVerifier sessions,
                                 Optional<VideoEpisodeAccessGuard> episodes,
                                 @Value("${app.messaging.outbound-episode-cache-ttl:500ms}") Duration episodeCacheTtl,
                                 RuntimeSettingsProvider runtimeSettings) {
        this.registry = registry;
        this.sessions = sessions;
        this.episodes = episodes;
        this.episodeCacheTtlNanos = episodeCacheTtl == null || episodeCacheTtl.isNegative() ? 0L : episodeCacheTtl.toNanos();
        this.runtimeSettings = runtimeSettings == null ? RuntimeSettingsProvider.DEFAULTS : runtimeSettings;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        SimpMessageType messageType = SimpMessageHeaderAccessor.getMessageType(message.getHeaders());
        if (messageType == SimpMessageType.CONNECT_ACK
                || StompCommand.CONNECTED.equals(StompHeaderAccessor.getCommand(message.getHeaders()))) {
            return decorateConnectedFrame(message);
        }
        if (messageType != SimpMessageType.MESSAGE) return message;
        var session = registry.find(SimpMessageHeaderAccessor.getSessionId(message.getHeaders()));
        if (session == null) return null;
        String destination = SimpMessageHeaderAccessor.getDestination(message.getHeaders());
        if (destination == null) return null;
        try {
            String role = null;
            if (session.userId() != null) {
                if (session.authSessionId() == null || session.tokenVersion() == null) return null;
                AuthenticatedAccount account = sessions.authenticate(
                        session.userId(), session.authSessionId(), session.tokenVersion()).orElse(null);
                if (account == null) return null;
                role = account.isNativeClient() ? null : account.getRole();
            }
            var episode = EPISODE.matcher(destination);
            if (episode.matches()) {
                long id = Long.parseLong(episode.group(1));
                return id > 0 && episodes.isPresent() && resolveEpisodeAccess(session.userId(), id) ? message : null;
            }
            if (destination.startsWith("/topic/admin")) {
                return "ADMIN".equals(role) || "EDITOR".equals(role) ? message : null;
            }
            if (isDirectMessageDestination(destination)) {
                return session.userId() != null
                        && RuntimeSettingsProvider.FeatureModules.of(runtimeSettings).messages()
                        ? message : null;
            }
            return session.userId() != null ? message : null;
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    private Message<?> decorateConnectedFrame(Message<?> message) {
        boolean messagesEnabled;
        try {
            messagesEnabled = RuntimeSettingsProvider.FeatureModules.of(runtimeSettings).messages();
        } catch (RuntimeException unavailable) {
            messagesEnabled = false;
        }
        String headerValue = Boolean.toString(messagesEnabled);
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor != null && accessor.isMutable()) {
            accessor.setNativeHeader(FEATURE_MESSAGES_HEADER, headerValue);
            return message;
        }
        StompHeaderAccessor copy = StompHeaderAccessor.wrap(message);
        copy.setNativeHeader(FEATURE_MESSAGES_HEADER, headerValue);
        return MessageBuilder.createMessage(message.getPayload(), copy.getMessageHeaders());
    }

    private static boolean isDirectMessageDestination(String destination) {
        String normalized = destination.startsWith("/user/") ? destination.substring(5) : destination;
        return "/exchange/amq.direct/messages".equals(normalized)
                || normalized.startsWith("/exchange/amq.direct/messages-user")
                || "/exchange/amq.direct/read".equals(normalized)
                || normalized.startsWith("/exchange/amq.direct/read-user")
                || "/exchange/amq.direct/read-bulk".equals(normalized)
                || normalized.startsWith("/exchange/amq.direct/read-bulk-user");
    }

    private boolean resolveEpisodeAccess(Long userId, long episodeId) {
        if (episodeCacheTtlNanos <= 0L) {
            return episodes.get().canAccess(userId, episodeId);
        }
        long now = System.nanoTime();
        EpisodeKey key = new EpisodeKey(userId, episodeId);
        CachedAccess cached = episodeCache.get(key);
        if (cached != null && now - cached.createdAtNanos() < episodeCacheTtlNanos) {
            return cached.allowed();
        }
        if (episodeCache.size() >= MAX_CACHE_ENTRIES) {
            episodeCache.clear();
        }
        boolean allowed = episodes.get().canAccess(userId, episodeId);
        episodeCache.put(key, new CachedAccess(allowed, now));
        return allowed;
    }

    private record EpisodeKey(Long userId, long episodeId) {
    }

    private record CachedAccess(boolean allowed, long createdAtNanos) {
    }
}
