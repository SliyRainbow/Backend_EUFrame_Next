package com.eypasoft.euframe.common.security;

/** Request identity plus the server-side login session that authenticated it. */
public record AuthenticatedSession(AuthenticatedAccount account, Long sessionId) implements AuthenticatedAccount {
    @Override public Long getId() { return account.getId(); }
    @Override public String getUsername() { return account.getUsername(); }
    @Override public String getNickname() { return account.getNickname(); }
    @Override public String getRole() { return account.getRole(); }
    @Override public Integer getStatus() { return account.getStatus(); }
    @Override public Long getTokenVersion() { return account.getTokenVersion(); }
    @Override public Long getSessionId() { return sessionId; }
}
