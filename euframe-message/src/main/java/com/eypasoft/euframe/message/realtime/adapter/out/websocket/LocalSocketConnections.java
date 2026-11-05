package com.eypasoft.euframe.message.realtime.adapter.out.websocket;

import com.eypasoft.euframe.message.realtime.application.port.out.SocketConnectionPort;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.WebSocketHandlerDecorator;

import java.util.concurrent.ConcurrentHashMap;

/** Tracks actual transports, so a missed STOMP event cannot renew a closed socket indefinitely. */
@Component
public class LocalSocketConnections implements SocketConnectionPort {
    private final ConcurrentHashMap<String, WebSocketSession> sessions = new ConcurrentHashMap<>();

    public WebSocketHandler decorate(WebSocketHandler handler) {
        return new WebSocketHandlerDecorator(handler) {
            @Override
            public void afterConnectionEstablished(WebSocketSession session) throws Exception {
                sessions.put(session.getId(), session);
                try {
                    super.afterConnectionEstablished(session);
                } catch (Exception failure) {
                    sessions.remove(session.getId(), session);
                    throw failure;
                }
            }

            @Override
            public void afterConnectionClosed(WebSocketSession session, CloseStatus closeStatus) throws Exception {
                sessions.remove(session.getId(), session);
                super.afterConnectionClosed(session, closeStatus);
            }
        };
    }

    @Override
    public boolean isOpen(String sessionId) {
        WebSocketSession session = sessions.get(sessionId);
        if (session == null) return false;
        if (session.isOpen()) return true;
        sessions.remove(sessionId, session);
        return false;
    }
}
