package com.eypasoft.euframe.message.realtime.security;

import com.eypasoft.euframe.message.danmaku.application.VideoEpisodeAccessGuard;
import com.eypasoft.euframe.user.api.AccessSessionVerifier;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.stereotype.Component;
import java.util.Optional;
import java.util.regex.Pattern;

/** Existing subscriptions must not outlive revocation, role changes or media access changes. */
@Component
public class StompOutboundSecurity implements ChannelInterceptor {
    private static final Pattern EPISODE = Pattern.compile("^/topic/video-episode\\.(?:stats\\.)?([0-9]{1,19})$");
    private final RealtimeSessionRegistry registry;
    private final AccessSessionVerifier sessions;
    private final Optional<VideoEpisodeAccessGuard> episodes;

    public StompOutboundSecurity(RealtimeSessionRegistry registry, AccessSessionVerifier sessions,
                                 Optional<VideoEpisodeAccessGuard> episodes) {
        this.registry = registry;
        this.sessions = sessions;
        this.episodes = episodes;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        if (SimpMessageHeaderAccessor.getMessageType(message.getHeaders()) != SimpMessageType.MESSAGE) return message;
        var session = registry.find(SimpMessageHeaderAccessor.getSessionId(message.getHeaders()));
        if (session == null) return null;
        String destination = SimpMessageHeaderAccessor.getDestination(message.getHeaders());
        if (destination == null) return null;
        try {
            String role = null;
            if (session.userId() != null) {
                if (session.authSessionId() == null || session.tokenVersion() == null) return null;
                var account = sessions.authenticate(session.userId(), session.authSessionId(), session.tokenVersion()).orElse(null);
                if (account == null) return null;
                role = account.isNativeClient() ? null : account.getRole();
            }
            var episode = EPISODE.matcher(destination);
            if (episode.matches()) {
                long id = Long.parseLong(episode.group(1));
                return id > 0 && episodes.isPresent() && episodes.get().canAccess(session.userId(), id) ? message : null;
            }
            if (destination.startsWith("/topic/admin")) {
                return "ADMIN".equals(role) || "EDITOR".equals(role) ? message : null;
            }
            // User destinations have already been resolved to transport-specific
            // broker queues. They still require a current authenticated session.
            return session.userId() != null ? message : null;
        } catch (RuntimeException unavailable) {
            return null;
        }
    }
}
