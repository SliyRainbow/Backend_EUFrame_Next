package com.eypasoft.euframe.user.api;

import com.eypasoft.euframe.common.security.AuthenticatedAccount;

/** Stable, read-only identity projection shared with other application modules. */
public record IdentityAccountView(
        Long id, String username, String nickname, String avatar, String bio,
        String role, Integer status, Long tokenVersion, Integer level
) implements AuthenticatedAccount {
    public String displayName() {
        if (nickname != null && !nickname.isBlank()) return nickname.trim();
        if (username != null && !username.isBlank()) return username.trim();
        return "用户" + id;
    }
    @Override public Long getId() { return id; }
    @Override public String getUsername() { return username; }
    @Override public String getNickname() { return nickname; }
    @Override public String getRole() { return role; }
    @Override public Integer getStatus() { return status; }
    @Override public Long getTokenVersion() { return tokenVersion; }
    public boolean active() { return Integer.valueOf(1).equals(status); }
    public long currentTokenVersion() { return tokenVersion == null ? 0L : tokenVersion; }
}
