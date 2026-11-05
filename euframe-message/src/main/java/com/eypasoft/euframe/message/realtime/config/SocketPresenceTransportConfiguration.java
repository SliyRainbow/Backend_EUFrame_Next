package com.eypasoft.euframe.message.realtime.config;

import com.eypasoft.euframe.message.realtime.adapter.out.websocket.LocalSocketConnections;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketTransportRegistration;

@Configuration
public class SocketPresenceTransportConfiguration implements WebSocketMessageBrokerConfigurer {
    private final LocalSocketConnections connections;

    public SocketPresenceTransportConfiguration(LocalSocketConnections connections) {
        this.connections = connections;
    }

    @Override
    public void configureWebSocketTransport(WebSocketTransportRegistration registration) {
        registration.addDecoratorFactory(connections::decorate);
    }
}
