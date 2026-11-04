package com.eypasoft.euframe.message.realtime.config;

import com.eypasoft.euframe.message.realtime.security.StompInboundSecurity;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.simp.config.ChannelRegistration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * B33 后 WebSocketConfig 只剩传输装配。本测试验证它把入站安全拦截器
 * 接入 clientInboundChannel——安全规则本身的测试在 StompInboundSecurityTest。
 */
class WebSocketConfigTest {

    @Test
    void inboundChannelIsWiredToTheSecurityInterceptor() {
        StompInboundSecurity security = mock(StompInboundSecurity.class);
        WebSocketConfig config = new WebSocketConfig(
                "localhost", 61613, "guest", "guest", "http://localhost:3000", security, mock(com.eypasoft.euframe.message.realtime.security.StompOutboundSecurity.class));
        ChannelRegistration registration = mock(ChannelRegistration.class);

        config.configureClientInboundChannel(registration);

        verify(registration).interceptors(any(StompInboundSecurity.class));
    }

    @Test
    void blankOriginEntriesAreDroppedFromHandshakeWhitelist() {
        WebSocketConfig config = new WebSocketConfig(
                "localhost", 61613, "guest", "guest",
                " http://a.com , ,http://b.com ", mock(StompInboundSecurity.class), mock(com.eypasoft.euframe.message.realtime.security.StompOutboundSecurity.class));

        assertThat(config.handshakeOrigins())
                .containsExactly("http://a.com", "http://b.com");
    }
}
