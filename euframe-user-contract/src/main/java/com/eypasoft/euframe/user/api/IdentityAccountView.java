package com.eypasoft.euframe.user.api;

import com.eypasoft.euframe.common.security.AuthenticatedAccount;

/** Stable, read-only identity projection shared with other application modules. */
public record IdentityAccountView(
        Long id, String username, String nickname, String avatar, String bio,
        String role, Integer status, Long tokenVersion, Integer level
) implements AuthenticatedAccount {
    public String displayName() {
        return resolveDisplayName(nickname, username, id);
    }

    public static String displayNameOf(IdentityAccountView account, long fallbackId) {
        if (account == null) return "用户" + fallbackId;
        return resolveDisplayName(account.nickname(), account.username(),
                account.id() != null ? account.id() : fallbackId);
    }

    private static String resolveDisplayName(String nickname, String username, Object fallbackId) {
        if (nickname != null && !nickname.isBlank()) return nickname.trim();
        if (username != null && !username.isBlank()) return username.trim();
        return "用户" + fallbackId;
    }
    @Override public Long getId() { return id; }
    @Override public String getUsername() { return username; }
    @Override public String getNickname() { return nickname; }
    @Override public String getRole() { return role; }
    @Override public Integer getStatus() { return status; }
    @Override public Long getTokenVersion() { return tokenVersion; }
    /** 能登录、能以自己的身份行动：只有正常账号（封禁与系统占位账号都不行，见 {@link AccountStatus}）。 */
    public boolean active() { return AccountStatus.of(status).canSignIn(); }
    public long currentTokenVersion() { return tokenVersion == null ? 0L : tokenVersion; }
}
