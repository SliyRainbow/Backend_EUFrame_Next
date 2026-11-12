package com.eypasoft.euframe.user.identity.application.port.in;

import java.time.Instant;

public interface RefreshSessionUseCase {
    IssuedSession openSession(long userId, long tokenVersion);
    RotatedSession rotate(String token);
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
