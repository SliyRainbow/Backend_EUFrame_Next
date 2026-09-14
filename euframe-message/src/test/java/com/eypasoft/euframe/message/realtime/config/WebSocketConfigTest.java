package com.eypasoft.euframe.message.realtime.config;

import com.eypasoft.euframe.common.utils.RateLimiter;
import com.eypasoft.euframe.common.utils.JwtUtil;
import com.eypasoft.euframe.message.danmaku.application.VideoEpisodeAccessGuard;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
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

    @Test
    void connectWithValidWsTicketSetsPrincipalAndSessionAttributes() {
        JwtUtil jwtUtil = mock(JwtUtil.class);
        IdentityAccountDirectory accounts = mock(IdentityAccountDirectory.class);
        WebSocketConfig wsConfig = new WebSocketConfig(
                "localhost", 61613, "guest", "guest", "http://localhost:3000",
                jwtUtil, accounts, rateLimiter, Optional.of(episodeAccessGuard));
        when(jwtUtil.verifyToken("good"))
                .thenReturn(new JwtUtil.VerifiedToken(42L, 7L, JwtUtil.WEBSOCKET_SCOPE, "jti", 0L));
        when(accounts.findById(42L)).thenReturn(Optional.of(
                new IdentityAccountView(42L, "u", "nick", null, null, "EDITOR", 1, 7L, 1)));

        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
        accessor.setNativeHeader("Authorization", "Bearer good");
        java.util.Map<String, Object> sessionAttributes = new java.util.HashMap<>();
        accessor.setHeader("simpSessionAttributes", sessionAttributes);

        preSendConnect(wsConfig, accessor);

        assertThat(accessor.getUser()).isNotNull();
        assertThat(accessor.getUser().getName()).isEqualTo("42");
        assertThat(sessionAttributes.get("user-id")).isEqualTo(42L);
        assertThat(sessionAttributes.get("user-role")).isEqualTo("EDITOR");
    }

    @Test
    void connectWithAccessScopeTicketGetsNoPrincipal() {
        JwtUtil jwtUtil = mock(JwtUtil.class);
        WebSocketConfig wsConfig = new WebSocketConfig(
                "localhost", 61613, "guest", "guest", "http://localhost:3000",
                jwtUtil, mock(IdentityAccountDirectory.class), rateLimiter,
                Optional.of(episodeAccessGuard));
        when(jwtUtil.verifyToken("access-token"))
                .thenReturn(new JwtUtil.VerifiedToken(42L, 7L, JwtUtil.ACCESS_SCOPE, "jti", 0L));

        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
        accessor.setNativeHeader("Authorization", "Bearer access-token");

        preSendConnect(wsConfig, accessor);

        assertThat(accessor.getUser()).isNull();
    }

    private void preSendConnect(WebSocketConfig wsConfig, StompHeaderAccessor accessor) {
        try {
            var handleConnect = WebSocketConfig.class.getDeclaredMethod("handleConnect", StompHeaderAccessor.class);
            handleConnect.setAccessible(true);
            handleConnect.invoke(wsConfig, accessor);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private StompHeaderAccessor sendAccessor(String destination, String userId) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SEND);
        accessor.setDestination(destination);
        if (userId != null) accessor.setUser(() -> userId);
        return accessor;
    }

}
