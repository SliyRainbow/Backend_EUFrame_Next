package com.eypasoft.euframe.message.realtime.config;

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
 * {@link StompInboundSecurity}——本类不承载业务或安全规则（B33）。
 */
@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    private final String relayHost;
    private final int relayPort;
    private final String relayLogin;
    private final String relayPasscode;

    /**
     * STOMP 握手白名单。逗号分隔，dev / prod 通过 application.yml 各自配置。
     *
     * 默认值复用 app.security.allowed-origins —— HTTP 接口允许哪些 origin，WebSocket 通常
     * 一致放行；这样按 profile 维护一份 allowed-origins 即可，不必 dev/preview/prod 各写两遍。
     * 如果某天 WS 需要更严格（比如生产 WS 走单独子域名），再单独覆写 ws-allowed-origins。
     */
    private final String wsAllowedOriginsRaw;
    private final StompInboundSecurity inboundSecurity;
    private final StompOutboundSecurity outboundSecurity;

    public WebSocketConfig(
            @Value("${stomp.relay.host}") String relayHost,
            @Value("${stomp.relay.port}") int relayPort,
            @Value("${stomp.relay.login}") String relayLogin,
            @Value("${stomp.relay.passcode}") String relayPasscode,
            @Value("${app.security.ws-allowed-origins:${app.security.allowed-origins:http://localhost:3000,http://127.0.0.1:3000}}") String wsAllowedOriginsRaw,
            StompInboundSecurity inboundSecurity, StompOutboundSecurity outboundSecurity
    ) {
        this.relayHost = relayHost;
        this.relayPort = relayPort;
        this.relayLogin = relayLogin;
        this.relayPasscode = relayPasscode;
        this.wsAllowedOriginsRaw = wsAllowedOriginsRaw;
        this.inboundSecurity = inboundSecurity;
        this.outboundSecurity = outboundSecurity;
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        // 之前 setAllowedOriginPatterns("*") 等于不设防——任何站都能从浏览器发起 SockJS 握手。
        // 现在按白名单收紧；新增域名时改 application.yml 即可，不必动代码。
        registry.addEndpoint("/ws", "/api/ws")
                .setAllowedOriginPatterns(handshakeOrigins())
                .withSockJS();
    }

    /** 逗号分隔白名单 → 去空白、剔除空项的数组；空配置交由 Spring 拒绝握手。 */
    String[] handshakeOrigins() {
        return java.util.Arrays.stream(wsAllowedOriginsRaw.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toArray(String[]::new);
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
