package com.eypasoft.euframe.common.security;

/**
 * Minimal authenticated-user view shared across modules.
 *
 * <p>Feature modules should depend on this contract instead of importing the
 * user module's persistence entity directly.</p>
 */
public interface AuthenticatedUser {

    Long getId();

    String getUsername();

    String getNickname();

    default boolean isNativeClient() {
        return false;
    }
}