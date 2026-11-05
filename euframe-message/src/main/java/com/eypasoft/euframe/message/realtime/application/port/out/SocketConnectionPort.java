package com.eypasoft.euframe.message.realtime.application.port.out;

/** Local transport liveness, independent of delivery of STOMP disconnect events. */
public interface SocketConnectionPort {
    boolean isOpen(String sessionId);
}
