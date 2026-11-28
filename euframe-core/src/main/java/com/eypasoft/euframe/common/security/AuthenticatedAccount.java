package com.eypasoft.euframe.common.security;

/**
 * Immutable authentication snapshot stored in Spring Security's context.
 *
 * <p>This contract deliberately contains no persistence behavior. Request handling must never
 * expose or mutate a JPA identity entity through the security principal.</p>
 */
public interface AuthenticatedAccount extends AuthenticatedUser {

    String getRole();

    Integer getStatus();

    Long getTokenVersion();

    default Long getSessionId() { return null; }
    /** Native user sessions cannot subscribe to operations-only event streams. */
    default boolean isNativeClient() { return false; }
}
