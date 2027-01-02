package com.eypasoft.euframe.message.realtime.security;

import com.eypasoft.euframe.security.RateLimiter;
import com.eypasoft.euframe.security.JwtUtil;
import com.eypasoft.euframe.content.api.danmaku.VideoEpisodeAccessGuard;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import com.eypasoft.euframe.user.api.AccessSessionVerifier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.springframework.messaging.MessageDeliveryException;
import static org.mockito.ArgumentMatchers.any;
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
    private AccessSessionVerifier sessions;

    @BeforeEach
    void setUp() {
        jwtUtil = mock(JwtUtil.class);
        accounts = mock(IdentityAccountDirectory.class);
        rateLimiter = mock(RateLimiter.class);
        episodeAccessGuard = mock(VideoEpisodeAccessGuard.class);
        sessions = mock(AccessSessionVerifier.class);
        when(sessions.authenticate(anyLong(), anyLong(), anyLong())).thenAnswer(call -> accounts.findById(call.getArgument(0))
                .filter(account -> account.active() && account.currentTokenVersion() == call.<Long>getArgument(2))
                .map(account -> new com.eypasoft.euframe.common.security.AuthenticatedSession(account, call.getArgument(1))));
        when(accounts.findById(anyLong())).thenAnswer(invocation -> Optional.of(
                new IdentityAccountView(invocation.getArgument(0), "u", "nick", null, null, "USER", 1, 7L, 1)));
        security = new StompInboundSecurity(jwtUtil, sessions, new RealtimeSessionRegistry(), rateLimiter,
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
        assertThat(security.authorizeSubscribe(subscribeAccessor(null, null, null))).isFalse();
    }

    @Test
    void clientsCannotPublishDirectlyToBrokerDestinations() {
        for (String destination : List.of("/topic/video-episode.12", "/topic/admin.reports",
                "/queue/private", "/exchange/euframe.realtime/events", "/user/42/queue/messages",
                "/app/unknown")) {
            assertThat(security.authorizeSend(sendAccessor(destination, null))).as(destination).isFalse();
            assertThat(security.authorizeSend(sendAccessor(destination, "42"))).as(destination).isFalse();
        }
        assertThat(security.authorizeSend(sendAccessor(null, "42"))).isFalse();
    }

    @Test
    void subscriptionsCannotUseWildcardsOrRawBrokerDestinations() {
        for (String destination : List.of("/topic/#", "/topic/*", "/topic/admin.#", "/queue/private",
                "/exchange/amq.topic/video-episode.12", "/user/42/queue/messages",
                "/user/exchange/amq.direct/arbitrary", "/topic/video-episode.999999999999999999999",
                "/topic/video-episode.0")) {
            assertThat(security.authorizeSubscribe(subscribeAccessor(destination, "42", "ADMIN")))
                    .as(destination).isFalse();
        }
    }

    @Test
    void privateMessagesAndAcknowledgementsRequireAuthenticationAndRateLimits() {
        when(rateLimiter.tryAcquire(anyString(), anyInt(), anyLong())).thenReturn(true);
        for (String destination : List.of("/app/private-message", "/app/ack")) {
            assertThat(security.authorizeSend(sendAccessor(destination, null))).isFalse();
            assertThat(security.authorizeSend(sendAccessor(destination, "42"))).isTrue();
        }
        when(rateLimiter.tryAcquire(anyString(), anyInt(), anyLong())).thenReturn(false);
        assertThat(security.authorizeSend(sendAccessor("/app/private-message", "42"))).isFalse();
        when(rateLimiter.tryAcquire(anyString(), anyInt(), anyLong())).thenThrow(new IllegalStateException());
        assertThat(security.authorizeSend(sendAccessor("/app/ack", "42"))).isFalse();
    }

    @Test
    void oversizedEpisodeIdsAreRejectedWithoutThrowing() {
        assertThat(security.authorizeSend(sendAccessor("/app/video-episode.send.999999999999999999999", "42")))
                .isFalse();
    }

    @Test
    void handshakePrincipalDoesNotSubstituteForAValidWebSocketTicket() {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
        accessor.setUser(() -> "42");
        security.handleConnect(accessor);
        assertThat(accessor.getUser()).isNull();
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
                .thenReturn(new JwtUtil.VerifiedToken(42L, 7L, JwtUtil.WEBSOCKET_SCOPE, "jti", 0L, 10L));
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
    void nativeSessionsCannotSubscribeToOperationsEvenForAnAdministrator() {
        var principal = new com.eypasoft.euframe.common.security.AuthenticatedSession(
                new IdentityAccountView(42L, "admin", "Admin", null, null, "ADMIN", 1, 7L, null), 10L, true);
        when(sessions.authenticate(42L, 10L, 7L)).thenReturn(Optional.of(principal));
        assertThat(security.authorizeSubscribe(subscribeAccessor("/topic/admin.reports", "42", "ADMIN"))).isFalse();
    }

    @Test
    void connectWithAccessScopeTicketGetsNoPrincipal() {
        when(jwtUtil.verifyToken("access-token"))
                .thenReturn(new JwtUtil.VerifiedToken(42L, 7L, JwtUtil.ACCESS_SCOPE, "jti", 0L, 10L));

        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
        accessor.setNativeHeader("Authorization", "Bearer access-token");

        assertThatThrownBy(() -> security.handleConnect(accessor)).isInstanceOf(MessageDeliveryException.class);

        assertThat(accessor.getUser()).isNull();
    }

    @Test
    void connectWithStaleTokenVersionGetsNoPrincipal() {
        // 票据签发后用户改密（token_version 7 → 8）：票据本身未过期也必须失效。
        when(jwtUtil.verifyToken("stale"))
                .thenReturn(new JwtUtil.VerifiedToken(42L, 7L, JwtUtil.WEBSOCKET_SCOPE, "jti", 0L, 10L));
        when(accounts.findById(42L)).thenReturn(Optional.of(
                new IdentityAccountView(42L, "u", "nick", null, null, "USER", 1, 8L, 1)));

        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
        accessor.setNativeHeader("Authorization", "Bearer stale");

        assertThatThrownBy(() -> security.handleConnect(accessor)).isInstanceOf(MessageDeliveryException.class);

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
        accessor.setHeader("simpSessionAttributes", new HashMap<>(Map.of("auth-session-id", 10L, "token-version", 7L)));
        return accessor;
    }

    private StompHeaderAccessor subscribeAccessor(String destination, String userId, String role) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        if (destination != null) accessor.setDestination(destination);
        if (userId != null) accessor.setUser(() -> userId);
        Map<String, Object> sessionAttributes = new HashMap<>(Map.of("auth-session-id", 10L, "token-version", 7L));
        if (role != null) {
            sessionAttributes.put("user-role", role);
            when(accounts.findById(Long.parseLong(userId))).thenReturn(Optional.of(
                    new IdentityAccountView(Long.parseLong(userId), "u", "nick", null, null, role, 1, 7L, 1)));
        }
        accessor.setHeader("simpSessionAttributes", sessionAttributes);
        return accessor;
    }

    @Test
    void existingConnectionCannotSendOrSubscribeAfterSessionRevocation() {
        when(sessions.authenticate(42L, 10L, 7L)).thenReturn(Optional.empty());
        assertThat(security.authorizeSend(sendAccessor("/app/private-message", "42"))).isFalse();
        assertThat(security.authorizeSubscribe(subscribeAccessor("/user/exchange/amq.direct/messages", "42", null)))
                .isFalse();
    }

    @Test
    void respectsMaintenanceModeGuestBrowseAndDanmakuRuntimeSwitches() {
        var settings = mock(com.eypasoft.euframe.common.service.RuntimeSettingsProvider.class);
        var governed = new StompInboundSecurity(jwtUtil, sessions, new RealtimeSessionRegistry(), rateLimiter,
                Optional.of(episodeAccessGuard), settings);
        when(episodeAccessGuard.canAccess(any(), anyLong())).thenReturn(true);
        when(rateLimiter.tryAcquire(anyString(), anyInt(), anyLong())).thenReturn(true);

        when(settings.allowGuestBrowse()).thenReturn(false);
        when(settings.featureModules()).thenReturn(
                com.eypasoft.euframe.common.service.RuntimeSettingsProvider.FeatureModules.ALL_ENABLED);
        when(settings.maintenance()).thenReturn(
                com.eypasoft.euframe.common.service.RuntimeSettingsProvider.MaintenanceSettings.DISABLED);
        assertThat(governed.authorizeSubscribe(subscribeAccessor("/topic/video-episode.1", null, null))).isFalse();
        assertThat(governed.authorizeSubscribe(subscribeAccessor("/topic/video-episode.1", "42", "USER"))).isTrue();

        when(settings.allowDanmaku()).thenReturn(false);
        assertThat(governed.authorizeSend(sendAccessor("/app/video-episode.send.1", "42"))).isFalse();
        when(settings.allowDanmaku()).thenReturn(true);
        assertThat(governed.authorizeSend(sendAccessor("/app/video-episode.send.1", "42"))).isTrue();

        when(settings.maintenance()).thenReturn(
                new com.eypasoft.euframe.common.service.RuntimeSettingsProvider.MaintenanceSettings(true, "维护中"));
        assertThat(governed.authorizeSubscribe(subscribeAccessor("/user/exchange/amq.direct/messages", "42", "USER")))
                .isFalse();
        assertThat(governed.authorizeSend(sendAccessor("/app/private-message", "42"))).isFalse();
        assertThat(governed.authorizeSubscribe(subscribeAccessor("/topic/admin.reports", "43", "ADMIN"))).isTrue();
    }

    @Test
    void disablingMessagesModuleBlocksDirectMessageStompWhileKeepingNotificationsAndErrorsOpen() {
        var settings = mock(com.eypasoft.euframe.common.service.RuntimeSettingsProvider.class);
        var governed = new StompInboundSecurity(jwtUtil, sessions, new RealtimeSessionRegistry(), rateLimiter,
                Optional.of(episodeAccessGuard), settings);
        when(rateLimiter.tryAcquire(anyString(), anyInt(), anyLong())).thenReturn(true);
        when(settings.maintenance()).thenReturn(
                com.eypasoft.euframe.common.service.RuntimeSettingsProvider.MaintenanceSettings.DISABLED);
        when(settings.featureModules()).thenReturn(new com.eypasoft.euframe.common.service.RuntimeSettingsProvider.FeatureModules(
                true, true, true, true, true, true, true, true, true, true, true, true, true, false));

        for (String dmSubscribe : List.of(
                "/user/exchange/amq.direct/messages",
                "/user/exchange/amq.direct/read",
                "/user/exchange/amq.direct/read-bulk")) {
            var accessor = subscribeAccessor(dmSubscribe, "42", "USER");
            var frame = org.springframework.messaging.support.MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
            assertThat(governed.preSend(frame, null)).as(dmSubscribe).isNull();
        }
        for (String dmSend : List.of("/app/private-message", "/app/ack")) {
            var accessor = sendAccessor(dmSend, "42");
            var frame = org.springframework.messaging.support.MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
            assertThat(governed.preSend(frame, null)).as(dmSend).isNull();
        }

        for (String generalUserDest : List.of(
                "/user/exchange/amq.direct/notifications",
                "/user/exchange/amq.direct/errors")) {
            var accessor = subscribeAccessor(generalUserDest, "42", "USER");
            accessor.setLeaveMutable(true);
            var frame = org.springframework.messaging.support.MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
            assertThat(governed.preSend(frame, null)).as(generalUserDest).isSameAs(frame);
            assertThat(accessor.getFirstNativeHeader("durable")).isEqualTo("false");
            assertThat(accessor.getFirstNativeHeader("auto-delete")).isEqualTo("true");
            assertThat(governed.authorizeSubscribe(subscribeAccessor(generalUserDest, null, null)))
                    .as(generalUserDest + " anon").isFalse();
        }

        when(settings.featureModules()).thenReturn(
                com.eypasoft.euframe.common.service.RuntimeSettingsProvider.FeatureModules.ALL_ENABLED);
        assertThat(governed.authorizeSubscribe(subscribeAccessor("/user/exchange/amq.direct/messages", "42", "USER")))
                .isTrue();
        assertThat(governed.authorizeSend(sendAccessor("/app/private-message", "42"))).isTrue();
    }
}
