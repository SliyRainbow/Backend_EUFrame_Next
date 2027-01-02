package com.eypasoft.euframe.message.realtime.security;

import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.content.api.danmaku.VideoEpisodeAccessGuard;
import com.eypasoft.euframe.user.api.AccessSessionVerifier;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class StompOutboundSecurityTest {
    @Test
    void connectedFrameAdvertisesMessagesFeatureAvailability() {
        var settings = mock(RuntimeSettingsProvider.class);
        when(settings.featureModules()).thenReturn(RuntimeSettingsProvider.FeatureModules.ALL_ENABLED);
        var security = new StompOutboundSecurity(
                new RealtimeSessionRegistry(), mock(AccessSessionVerifier.class), Optional.empty(), Duration.ZERO, settings);

        var enabledHeaders = StompHeaderAccessor.create(StompCommand.CONNECTED);
        enabledHeaders.setNativeHeader("version", "1.2");
        enabledHeaders.setNativeHeader("heart-beat", "10000,10000");
        var enabledMsg = MessageBuilder.createMessage(new byte[0], enabledHeaders.getMessageHeaders());
        var enabledOut = security.preSend(enabledMsg, null);
        assertThat(enabledOut).isNotNull();
        var enabledOutAccessor = StompHeaderAccessor.wrap(enabledOut);
        assertThat(enabledOutAccessor.getCommand()).isEqualTo(StompCommand.CONNECTED);
        assertThat(enabledOutAccessor.getFirstNativeHeader(StompOutboundSecurity.FEATURE_MESSAGES_HEADER)).isEqualTo("true");
        assertThat(enabledOutAccessor.getFirstNativeHeader("version")).isEqualTo("1.2");
        assertThat(enabledOutAccessor.getFirstNativeHeader("heart-beat")).isEqualTo("10000,10000");

        when(settings.featureModules()).thenReturn(new RuntimeSettingsProvider.FeatureModules(
                true, true, true, true, true, true, true, true, true, true, true, true, true, false));
        var disabledHeaders = StompHeaderAccessor.create(StompCommand.CONNECTED);
        disabledHeaders.setLeaveMutable(true);
        disabledHeaders.setNativeHeader("version", "1.2");
        var disabledMsg = MessageBuilder.createMessage(new byte[0], disabledHeaders.getMessageHeaders());
        var disabledOut = security.preSend(disabledMsg, null);
        assertThat(disabledOut).isSameAs(disabledMsg);
        assertThat(StompHeaderAccessor.wrap(disabledOut)
                .getFirstNativeHeader(StompOutboundSecurity.FEATURE_MESSAGES_HEADER)).isEqualTo("false");

        when(settings.featureModules()).thenThrow(new RuntimeException("settings unavailable"));
        var fallbackHeaders = SimpMessageHeaderAccessor.create(SimpMessageType.CONNECT_ACK);
        var fallbackMsg = MessageBuilder.createMessage(new byte[0], fallbackHeaders.getMessageHeaders());
        var fallbackOut = security.preSend(fallbackMsg, null);
        assertThat(fallbackOut).isNotNull();
        assertThat(StompHeaderAccessor.wrap(fallbackOut)
                .getFirstNativeHeader(StompOutboundSecurity.FEATURE_MESSAGES_HEADER)).isEqualTo("false");

        var receiptHeaders = StompHeaderAccessor.create(StompCommand.RECEIPT);
        receiptHeaders.setReceiptId("ready-notifications");
        var receiptMsg = MessageBuilder.createMessage(new byte[0], receiptHeaders.getMessageHeaders());
        assertThat(security.preSend(receiptMsg, null)).isSameAs(receiptMsg);
    }

    @Test
    void anExistingOperationsSubscriptionDoesNotReceiveNativeClientMessages() {
        var registry = new RealtimeSessionRegistry();
        registry.register("native", 42L, 10L, 2L);
        var sessions = mock(AccessSessionVerifier.class);
        when(sessions.authenticate(42L, 10L, 2L)).thenReturn(Optional.of(new com.eypasoft.euframe.common.security.AuthenticatedSession(
                new IdentityAccountView(42L, "u", "U", null, null, "ADMIN", 1, 2L, null), 10L, true)));
        var security = new StompOutboundSecurity(registry, sessions, Optional.empty());
        var headers = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
        headers.setSessionId("native");
        headers.setDestination("/topic/admin.reports");
        assertThat(security.preSend(MessageBuilder.createMessage(new byte[0], headers.getMessageHeaders()), null)).isNull();
    }

    @Test
    void anExistingSubscriptionStopsReceivingWhenItsSessionIsRevoked() {
        var registry = new RealtimeSessionRegistry();
        registry.register("socket", 42L, 10L, 2L);
        var sessions = mock(AccessSessionVerifier.class);
        when(sessions.authenticate(42L, 10L, 2L)).thenReturn(Optional.of(new com.eypasoft.euframe.common.security.AuthenticatedSession(
                new IdentityAccountView(42L, "u", "U", null, null, "USER", 1, 2L, null), 10L)), Optional.empty());
        var accounts = mock(IdentityAccountDirectory.class);
        when(accounts.findById(42L)).thenReturn(Optional.of(new IdentityAccountView(
                42L, "u", "U", null, null, "USER", 1, 2L, 1)));
        var security = new StompOutboundSecurity(registry, sessions, Optional.empty());
        var headers = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
        headers.setSessionId("socket");
        headers.setDestination("/user/exchange/amq.direct/messages");
        var message = MessageBuilder.createMessage(new byte[0], headers.getMessageHeaders());
        assertThat(security.preSend(message, null)).isSameAs(message);
        assertThat(security.preSend(message, null)).isNull();
    }

    @Test
    void publicEpisodeStreamsStillRequireTheirCurrentMediaGate() {
        var registry = new RealtimeSessionRegistry();
        registry.register("anonymous", null, null, null);
        var gate = mock(VideoEpisodeAccessGuard.class);
        when(gate.canAccess(null, 12L)).thenReturn(true, false);
        var security = new StompOutboundSecurity(registry, mock(AccessSessionVerifier.class),
                Optional.of(gate));
        var headers = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
        headers.setSessionId("anonymous");
        headers.setDestination("/topic/video-episode.12");
        var message = MessageBuilder.createMessage(new byte[0], headers.getMessageHeaders());
        assertThat(security.preSend(message, null)).isSameAs(message);
        assertThat(security.preSend(message, null)).isNull();
    }

    @Test
    void shortDecisionCacheCoalescesBurstChecksAndExpiresDeterministically() throws InterruptedException {
        var registry = new RealtimeSessionRegistry();
        registry.register("viewer-1", null, null, null);
        registry.register("viewer-2", null, null, null);
        var gate = mock(VideoEpisodeAccessGuard.class);
        when(gate.canAccess(null, 99L)).thenReturn(true, false);
        var security = new StompOutboundSecurity(registry, mock(AccessSessionVerifier.class),
                Optional.of(gate), java.time.Duration.ofMillis(40));

        var headers1 = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
        headers1.setSessionId("viewer-1");
        headers1.setDestination("/topic/video-episode.99");
        var msg1 = MessageBuilder.createMessage(new byte[0], headers1.getMessageHeaders());

        var headers2 = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
        headers2.setSessionId("viewer-2");
        headers2.setDestination("/topic/video-episode.99");
        var msg2 = MessageBuilder.createMessage(new byte[0], headers2.getMessageHeaders());

        assertThat(security.preSend(msg1, null)).isSameAs(msg1);
        assertThat(security.preSend(msg2, null)).isSameAs(msg2);
        org.mockito.Mockito.verify(gate, org.mockito.Mockito.times(1)).canAccess(null, 99L);

        Thread.sleep(60L);
        assertThat(security.preSend(msg1, null)).isNull();
        org.mockito.Mockito.verify(gate, org.mockito.Mockito.times(2)).canAccess(null, 99L);
    }

    @Test
    void disablingMessagesModuleDropsOutboundDirectMessagesWhileKeepingNotificationsAndErrors() {
        var registry = new RealtimeSessionRegistry();
        registry.register("socket", 42L, 10L, 2L);
        var sessions = mock(AccessSessionVerifier.class);
        when(sessions.authenticate(42L, 10L, 2L)).thenReturn(Optional.of(new com.eypasoft.euframe.common.security.AuthenticatedSession(
                new IdentityAccountView(42L, "u", "U", null, null, "USER", 1, 2L, null), 10L)));
        var settings = mock(RuntimeSettingsProvider.class);
        when(settings.featureModules()).thenReturn(RuntimeSettingsProvider.FeatureModules.ALL_ENABLED);
        var security = new StompOutboundSecurity(registry, sessions, Optional.empty(), Duration.ZERO, settings);

        var initialHeaders = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
        initialHeaders.setSessionId("socket");
        initialHeaders.setDestination("/user/exchange/amq.direct/messages");
        var initialMsg = MessageBuilder.createMessage(new byte[0], initialHeaders.getMessageHeaders());
        assertThat(security.preSend(initialMsg, null)).isSameAs(initialMsg);

        when(settings.featureModules()).thenReturn(new RuntimeSettingsProvider.FeatureModules(
                true, true, true, true, true, true, true, true, true, true, true, true, true, false));

        for (String dmDest : List.of(
                "/exchange/amq.direct/messages",
                "/exchange/amq.direct/read",
                "/exchange/amq.direct/read-bulk",
                "/user/exchange/amq.direct/messages",
                "/user/exchange/amq.direct/read",
                "/user/exchange/amq.direct/read-bulk",
                "/exchange/amq.direct/messages-usersocket")) {
            var headers = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
            headers.setSessionId("socket");
            headers.setDestination(dmDest);
            var msg = MessageBuilder.createMessage(new byte[0], headers.getMessageHeaders());
            assertThat(security.preSend(msg, null)).as(dmDest).isNull();
        }

        for (String allowedDest : List.of(
                "/exchange/amq.direct/notifications",
                "/user/exchange/amq.direct/notifications",
                "/exchange/amq.direct/errors",
                "/user/exchange/amq.direct/errors")) {
            var headers = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
            headers.setSessionId("socket");
            headers.setDestination(allowedDest);
            var msg = MessageBuilder.createMessage(new byte[0], headers.getMessageHeaders());
            assertThat(security.preSend(msg, null)).as(allowedDest).isSameAs(msg);
        }
    }
}
