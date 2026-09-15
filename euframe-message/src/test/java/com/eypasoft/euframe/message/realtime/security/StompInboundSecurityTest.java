package com.eypasoft.euframe.message.realtime.security;

import com.eypasoft.euframe.common.utils.RateLimiter;
import com.eypasoft.euframe.common.utils.JwtUtil;
import com.eypasoft.euframe.message.danmaku.application.VideoEpisodeAccessGuard;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * B33：STOMP 入站安全策略的单元测试——CONNECT 鉴权、SUBSCRIBE 白名单
 * （user 队列/管理前缀/剧集分级）、SEND 限流与 fail-closed。拆出后不再
 * 需要经配置类反射调用，全部为直接方法级断言。
 */
class StompInboundSecurityTest {

    private StompInboundSecurity security;
    private JwtUtil jwtUtil;
    private IdentityAccountDirectory accounts;
    private RateLimiter rateLimiter;
    private VideoEpisodeAccessGuard episodeAccessGuard;

    @BeforeEach
    void setUp() {
        jwtUtil = mock(JwtUtil.class);
        accounts = mock(IdentityAccountDirectory.class);
        rateLimiter = mock(RateLimiter.class);
        episodeAccessGuard = mock(VideoEpisodeAccessGuard.class);
        security = new StompInboundSecurity(jwtUtil, accounts, rateLimiter,
                Optional.of(episodeAccessGuard));
    }

    // ==================== SEND：弹幕 ====================

    @Test
    void anonymousUsersCannotSendDanmaku() {
        assertThat(security.authorizeSend(sendAccessor("/app/video-episode.send.12", null))).isFalse();
    }

    @Test
    void loggedInUserCanSendToAccessibleEpisodeWithinRateLimit() {
        when(episodeAccessGuard.canAccess(42L, 12L)).thenReturn(true);
        when(rateLimiter.tryAcquire(anyString(), anyInt(), anyLong())).thenReturn(true);

        assertThat(security.authorizeSend(sendAccessor("/app/video-episode.send.12", "42"))).isTrue();
        verify(episodeAccessGuard).canAccess(42L, 12L);
        verify(rateLimiter).tryAcquire("ws:danmaku:user:42:burst",
                StompInboundSecurity.DANMAKU_USER_BURST_LIMIT, StompInboundSecurity.DANMAKU_USER_BURST_SECONDS);
        verify(rateLimiter).tryAcquire("ws:danmaku:user:42:minute",
                StompInboundSecurity.DANMAKU_USER_MINUTE_LIMIT, StompInboundSecurity.DANMAKU_USER_MINUTE_SECONDS);
        verify(rateLimiter).tryAcquire("ws:danmaku:room:episode:12:burst",
                StompInboundSecurity.DANMAKU_ROOM_BURST_LIMIT, StompInboundSecurity.DANMAKU_ROOM_BURST_SECONDS);
    }

    @Test
    void malformedOrDeniedVideoDestinationIsRejected() {
        assertThat(security.authorizeSend(sendAccessor("/app/video-episode.send.not-a-number", "42"))).isFalse();

        when(episodeAccessGuard.canAccess(42L, 12L)).thenReturn(false);
        assertThat(security.authorizeSend(sendAccessor("/app/video-episode.send.12", "42"))).isFalse();
    }

    @Test
    void rateLimiterOutageFailsClosedForDanmakuSend() {
        when(episodeAccessGuard.canAccess(42L, 12L)).thenReturn(true);
        when(rateLimiter.tryAcquire(anyString(), anyInt(), anyLong()))
                .thenThrow(new RuntimeException("redis down"));

        assertThat(security.authorizeSend(sendAccessor("/app/video-episode.send.12", "42"))).isFalse();
    }

    // ==================== SUBSCRIBE：目的地白名单 ====================

    @Test
    void anonymousCannotSubscribeUserQueues() {
        assertThat(security.authorizeSubscribe(subscribeAccessor("/user/exchange/amq.direct/messages", null, null)))
                .isFalse();
    }

    @Test
    void loggedInUserCanSubscribeOwnUserQueue() {
        assertThat(security.authorizeSubscribe(subscribeAccessor("/user/exchange/amq.direct/messages", "42", null)))
                .isTrue();
    }

    @Test
    void adminTopicsRequireEditorOrAdminRole() {
        StompHeaderAccessor user = subscribeAccessor("/topic/admin.reports", "42", "USER");
        assertThat(security.authorizeSubscribe(user)).isFalse();

        StompHeaderAccessor editor = subscribeAccessor("/topic/admin.reports", "42", "EDITOR");
        assertThat(security.authorizeSubscribe(editor)).isTrue();

        StompHeaderAccessor admin = subscribeAccessor("/topic/admin.reports", "43", "ADMIN");
        assertThat(security.authorizeSubscribe(admin)).isTrue();
    }

    @Test
    void videoEpisodeTopicSubscriptionsGoThroughAccessGuard() {
        when(episodeAccessGuard.canAccess(null, 30L)).thenReturn(false);
        when(episodeAccessGuard.canAccess(42L, 30L)).thenReturn(true);

        // 游客不可看的剧集被拒
        assertThat(security.authorizeSubscribe(subscribeAccessor("/topic/video-episode.30", null, null))).isFalse();
        // 可看用户放行；stats 变体（在看人数）同一门禁
        assertThat(security.authorizeSubscribe(subscribeAccessor("/topic/video-episode.30", "42", null))).isTrue();
        assertThat(security.authorizeSubscribe(subscribeAccessor("/topic/video-episode.stats.30", "42", null))).isTrue();
        verify(episodeAccessGuard, org.mockito.Mockito.times(2)).canAccess(42L, 30L);
    }

    @Test
    void publicTopicsRemainOpenWhenTheGuardAllowsAnonymous() {
        when(episodeAccessGuard.canAccess(null, 1L)).thenReturn(true);

        assertThat(security.authorizeSubscribe(subscribeAccessor("/topic/video-episode.stats.1", null, null)))
                .isTrue();
        assertThat(security.authorizeSubscribe(subscribeAccessor(null, null, null))).isTrue();
    }

    @Test
    void userSubscriptionsAreAlwaysEphemeral() {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        accessor.setDestination("/user/exchange/amq.direct/messages");
        accessor.setNativeHeader("durable", "true");
        accessor.setNativeHeader("auto-delete", "false");

        security.configureEphemeralUserQueue(accessor);

        assertThat(accessor.getFirstNativeHeader("durable")).isEqualTo("false");
        assertThat(accessor.getFirstNativeHeader("auto-delete")).isEqualTo("true");
        assertThat(accessor.getFirstNativeHeader("exclusive")).isEqualTo("true");
        assertThat(accessor.getFirstNativeHeader("x-expires"))
                .isEqualTo(StompInboundSecurity.USER_QUEUE_EXPIRES_MS);
    }

    // ==================== CONNECT：票据鉴权 ====================

    @Test
    void connectWithValidWsTicketSetsPrincipalAndSessionAttributes() {
        when(jwtUtil.verifyToken("good"))
                .thenReturn(new JwtUtil.VerifiedToken(42L, 7L, JwtUtil.WEBSOCKET_SCOPE, "jti", 0L));
        when(accounts.findById(42L)).thenReturn(Optional.of(
                new IdentityAccountView(42L, "u", "nick", null, null, "EDITOR", 1, 7L, 1)));

        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
        accessor.setNativeHeader("Authorization", "Bearer good");
        Map<String, Object> sessionAttributes = new HashMap<>();
        accessor.setHeader("simpSessionAttributes", sessionAttributes);

        security.handleConnect(accessor);

        assertThat(accessor.getUser()).isNotNull();
        assertThat(accessor.getUser().getName()).isEqualTo("42");
        assertThat(sessionAttributes.get("user-id")).isEqualTo(42L);
        assertThat(sessionAttributes.get("user-role")).isEqualTo("EDITOR");
    }

    @Test
    void connectWithAccessScopeTicketGetsNoPrincipal() {
        when(jwtUtil.verifyToken("access-token"))
                .thenReturn(new JwtUtil.VerifiedToken(42L, 7L, JwtUtil.ACCESS_SCOPE, "jti", 0L));

        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
        accessor.setNativeHeader("Authorization", "Bearer access-token");

        security.handleConnect(accessor);

        assertThat(accessor.getUser()).isNull();
    }

    @Test
    void connectWithStaleTokenVersionGetsNoPrincipal() {
        // 票据签发后用户改密（token_version 7 → 8）：票据本身未过期也必须失效。
        when(jwtUtil.verifyToken("stale"))
                .thenReturn(new JwtUtil.VerifiedToken(42L, 7L, JwtUtil.WEBSOCKET_SCOPE, "jti", 0L));
        when(accounts.findById(42L)).thenReturn(Optional.of(
                new IdentityAccountView(42L, "u", "nick", null, null, "USER", 1, 8L, 1)));

        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
        accessor.setNativeHeader("Authorization", "Bearer stale");

        security.handleConnect(accessor);

        assertThat(accessor.getUser()).isNull();
    }

    @Test
    void connectPersistsDeviceIdIntoSessionAttributes() {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
        accessor.setNativeHeader("x-device-id", "device-abc");
        Map<String, Object> sessionAttributes = new HashMap<>();
        accessor.setHeader("simpSessionAttributes", sessionAttributes);

        security.handleConnect(accessor);

        assertThat(sessionAttributes.get("device-id")).isEqualTo("device-abc");
    }

    // ==================== 辅助 ====================

    private StompHeaderAccessor sendAccessor(String destination, String userId) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SEND);
        accessor.setDestination(destination);
        if (userId != null) accessor.setUser(() -> userId);
        return accessor;
    }

    private StompHeaderAccessor subscribeAccessor(String destination, String userId, String role) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        if (destination != null) accessor.setDestination(destination);
        if (userId != null) accessor.setUser(() -> userId);
        if (role != null) {
            Map<String, Object> sessionAttributes = new HashMap<>();
            sessionAttributes.put("user-role", role);
            accessor.setHeader("simpSessionAttributes", sessionAttributes);
        }
        return accessor;
    }
}
