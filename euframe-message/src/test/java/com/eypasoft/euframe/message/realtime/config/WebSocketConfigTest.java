package com.eypasoft.euframe.message.realtime.config;

import com.eypasoft.euframe.common.utils.RateLimiter;
import com.eypasoft.euframe.common.utils.JwtUtil;
import com.eypasoft.euframe.message.danmaku.application.VideoEpisodeAccessGuard;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WebSocketConfigTest {

    private WebSocketConfig config;
    private RateLimiter rateLimiter;
    private VideoEpisodeAccessGuard episodeAccessGuard;

    @BeforeEach
    void setUp() {
        rateLimiter = mock(RateLimiter.class);
        episodeAccessGuard = mock(VideoEpisodeAccessGuard.class);
        config = new WebSocketConfig(
                "localhost", 61613, "guest", "guest", "http://localhost:3000",
                mock(JwtUtil.class), mock(IdentityAccountDirectory.class), rateLimiter,
                Optional.of(episodeAccessGuard));
    }

    @Test
    void anonymousUsersCannotSendDanmaku() {
        StompHeaderAccessor accessor = sendAccessor("/app/video-episode.send.12", null);
        assertThat(config.authorizeSend(accessor)).isFalse();
    }

    @Test
    void loggedInUserCanSendToAccessibleEpisodeWithinRateLimit() {
        when(episodeAccessGuard.canAccess(42L, 12L)).thenReturn(true);
        when(rateLimiter.tryAcquire(anyString(), anyInt(), anyLong())).thenReturn(true);

        StompHeaderAccessor accessor = sendAccessor("/app/video-episode.send.12", "42");

        assertThat(config.authorizeSend(accessor)).isTrue();
        verify(episodeAccessGuard).canAccess(42L, 12L);
        verify(rateLimiter).tryAcquire("ws:danmaku:user:42:burst", 8, 10);
        verify(rateLimiter).tryAcquire("ws:danmaku:user:42:minute", 60, 60);
        verify(rateLimiter).tryAcquire("ws:danmaku:room:episode:12:burst", 30, 10);
    }

    @Test
    void malformedOrDeniedVideoDestinationIsRejected() {
        assertThat(config.authorizeSend(sendAccessor("/app/video-episode.send.not-a-number", "42"))).isFalse();

        when(episodeAccessGuard.canAccess(42L, 12L)).thenReturn(false);
        assertThat(config.authorizeSend(sendAccessor("/app/video-episode.send.12", "42"))).isFalse();
    }

    @Test
    void userSubscriptionsAreAlwaysEphemeral() {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        accessor.setDestination("/user/exchange/amq.direct/messages");
        accessor.setNativeHeader("durable", "true");
        accessor.setNativeHeader("auto-delete", "false");

        config.configureEphemeralUserQueue(accessor);

        assertThat(accessor.getFirstNativeHeader("durable")).isEqualTo("false");
        assertThat(accessor.getFirstNativeHeader("auto-delete")).isEqualTo("true");
        assertThat(accessor.getFirstNativeHeader("exclusive")).isEqualTo("true");
        assertThat(accessor.getFirstNativeHeader("x-expires")).isEqualTo("600000");
    }

    private StompHeaderAccessor sendAccessor(String destination, String userId) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SEND);
        accessor.setDestination(destination);
        if (userId != null) accessor.setUser(() -> userId);
        return accessor;
    }

}
