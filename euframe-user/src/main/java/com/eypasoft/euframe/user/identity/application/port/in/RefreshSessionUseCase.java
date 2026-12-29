package com.eypasoft.euframe.user.identity.application.port.in;

import com.eypasoft.euframe.user.identity.domain.SessionChannel;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

public interface RefreshSessionUseCase {
    IssuedSession openSession(long userId, long tokenVersion);
    IssuedSession openSession(long userId, long tokenVersion, SessionChannel channel);
    IssuedSession openApplicationSession(long userId, long tokenVersion, UUID applicationId);
    IssuedSession openFixedLifetimeSession(long userId, long tokenVersion, SessionChannel channel, Instant expiresAt);
    RotatedSession rotate(String token);
    RotatedSession rotate(String token, SessionChannel channel);
    RotatedSession rotateApplicationSession(String token, UUID applicationId);
    List<ActiveSession> listActiveSessions(long userId, Long currentSessionId);
    void revokeUserSession(long userId, long sessionId);
    void revokeOtherSessions(long userId, long currentSessionId);
    void revokeByRefreshToken(String token, SessionChannel channel);
    void revokeByRefreshToken(String token);
    void revokeApplicationRefreshToken(String token, UUID applicationId);
    void revokeByAccessSession(long userId, long sessionId);
    void revokeApplicationAccessSession(long userId, long sessionId, UUID applicationId);
    void revokeByUserAndApplication(long userId, UUID applicationId);
    void revokeByApplication(UUID applicationId);
    void revokeAllForUser(long userId);

    record ActiveSession(
            long id,
            long familyId,
            SessionChannel clientChannel,
            Instant issuedAt,
            Instant expiresAt,
            boolean current
    ) { }

    /** Cookie or OAuth token material returned only to the protocol adapter; never log or serialize this result. */
    record IssuedSession(long sessionId, String selector, String verifier, Instant expiresAt) {
        public IssuedSession {
            Objects.requireNonNull(selector, "selector");
            Objects.requireNonNull(verifier, "verifier");
            Objects.requireNonNull(expiresAt, "expiresAt");
        }

        public String cookieValue() { return selector + "." + verifier; }
        @Override public String toString() { return "IssuedSession[sessionId=" + sessionId + "]"; }
    }

    record RotatedSession(long userId, long tokenVersion, IssuedSession next) { }
}
