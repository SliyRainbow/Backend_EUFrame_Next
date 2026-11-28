package com.eypasoft.euframe.user.identity.application.port.in;

import com.eypasoft.euframe.user.identity.domain.SessionChannel;

import java.time.Instant;

public interface RefreshSessionUseCase {
    IssuedSession openSession(long userId, long tokenVersion);
    IssuedSession openSession(long userId, long tokenVersion, SessionChannel channel);
    RotatedSession rotate(String token);
    RotatedSession rotate(String token, SessionChannel channel);
    void revokeByRefreshToken(String token, SessionChannel channel);
    void revokeByRefreshToken(String token);
    void revokeByAccessSession(long userId, long sessionId);
    void revokeAllForUser(long userId);

    /** Cookie material returned only to the HTTP adapter; never log or serialize this result. */
    record IssuedSession(long sessionId, String selector, String verifier, Instant expiresAt) {
        public String cookieValue() { return selector + "." + verifier; }
        @Override public String toString() { return "IssuedSession[sessionId=" + sessionId + "]"; }
    }
    record RotatedSession(long userId, long tokenVersion, IssuedSession next) { }
}
