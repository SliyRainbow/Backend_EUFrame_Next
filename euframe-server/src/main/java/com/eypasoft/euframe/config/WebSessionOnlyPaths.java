package com.eypasoft.euframe.config;

/**
 * 仅允许官方第一方网页（{@code HttpOnly Cookie} 会话）访问的账号主权与凭证签发路径单一事实源。
 *
 * <p>任何外部 {@code Bearer} 令牌（含 OAuth 2.0 用户令牌与个人访问令牌 PAT）均严禁调用此类路径，
 * 防止令牌意外泄露后被用于篡改密码、换绑邮箱或套娃签发新的开发者应用与长期凭证。</p>
 */
final class WebSessionOnlyPaths {

    static final String[] ANT_PATTERNS = {
            "/api/v1/me/applications",
            "/api/v1/me/applications/**",
            "/api/v1/me/authorizations",
            "/api/v1/me/authorizations/**",
            "/api/v1/me/tokens",
            "/api/v1/me/tokens/**",
            "/api/v1/me/password",
            "/api/v1/me/email",
            "/api/v1/me/email/**"
    };

    private WebSessionOnlyPaths() { }

    static boolean matches(String path) {
        if (path == null) return false;
        return path.equals("/api/v1/me/applications") || path.startsWith("/api/v1/me/applications/")
                || path.equals("/api/v1/me/authorizations") || path.startsWith("/api/v1/me/authorizations/")
                || path.equals("/api/v1/me/tokens") || path.startsWith("/api/v1/me/tokens/")
                || path.equals("/api/v1/me/password")
                || path.equals("/api/v1/me/email") || path.startsWith("/api/v1/me/email/");
    }

    static boolean isBrowserCookieAuthOnly(String path) {
        if (path == null) return false;
        if ("/api/v1/auth/socket/ticket".equals(path)
                || "/api/v1/auth/sessions".equals(path)
                || path.startsWith("/api/v1/auth/sessions/")) return false;
        if ("/api/v1/system/bootstrap".equals(path)) return true;
        return path.startsWith("/api/v1/auth/");
    }
}
