package com.eypasoft.euframe.message.realtime.config;

import com.eypasoft.euframe.common.security.WebSocketOrigins;
import com.eypasoft.euframe.message.realtime.security.StompInboundSecurity;
import com.eypasoft.euframe.message.realtime.security.StompOutboundSecurity;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

/**
 * WebSocket 传输装配：端点注册、broker relay、心跳与入站拦截器接线。
 * 入站安全规则（CONNECT 鉴权 / SUBSCRIBE 白名单 / SEND 限流）见
 * {@link StompInboundSecurity}——本类不承载业务或安全规则。
 */
@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    private final String relayHost;
    private final int relayPort;
    private final String relayLogin;
    private final String relayPasscode;

    private final WebSocketOrigins origins;
    private final StompInboundSecurity inboundSecurity;
    private final StompOutboundSecurity outboundSecurity;

    public WebSocketConfig(
            @Value("${stomp.relay.host}") String relayHost,
            @Value("${stomp.relay.port}") int relayPort,
            @Value("${stomp.relay.login}") String relayLogin,
            @Value("${stomp.relay.passcode}") String relayPasscode,
            WebSocketOrigins origins,
            StompInboundSecurity inboundSecurity, StompOutboundSecurity outboundSecurity
    ) {
        this.relayHost = relayHost;
        this.relayPort = relayPort;
        this.relayLogin = relayLogin;
        this.relayPasscode = relayPasscode;
        this.origins = origins;
        this.inboundSecurity = inboundSecurity;
        this.outboundSecurity = outboundSecurity;
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        // 之前 setAllowedOriginPatterns("*") 等于不设防——任何站都能从浏览器发起 SockJS 握手。
        // 现在按白名单收紧；新增域名时改 application.yml 即可，不必动代码。
        registry.addEndpoint("/api/ws")
                .setAllowedOriginPatterns(origins.handshakePatterns())
                .withSockJS();
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.enableStompBrokerRelay("/topic", "/queue", "/exchange")
                .setRelayHost(relayHost).setRelayPort(relayPort)
                .setClientLogin(relayLogin).setClientPasscode(relayPasscode)
                .setSystemLogin(relayLogin).setSystemPasscode(relayPasscode)
                // 启用心跳：每 10 秒收发一次心跳，及时清理过期连接
                .setSystemHeartbeatSendInterval(10000)
                .setSystemHeartbeatReceiveInterval(10000)
                .setUserDestinationBroadcast("/topic/euframe.internal.unresolved-users")
                .setUserRegistryBroadcast("/topic/euframe.internal.user-registry");

        registry.setApplicationDestinationPrefixes("/app");
        registry.setUserDestinationPrefix("/user");
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(inboundSecurity);
    }

    @Override
    public void configureClientOutboundChannel(ChannelRegistration registration) {
        registration.interceptors(outboundSecurity);
    }
}
