package com.eypasoft.euframe.user.api;

/** Authoritative lifecycle check for the login session referenced by a signed token. */
public interface AccessSessionVerifier {
    boolean isActive(long userId, long sessionId);
    java.util.Optional<com.eypasoft.euframe.common.security.AuthenticatedAccount> authenticate(long userId, long sessionId, long tokenVersion);
}
