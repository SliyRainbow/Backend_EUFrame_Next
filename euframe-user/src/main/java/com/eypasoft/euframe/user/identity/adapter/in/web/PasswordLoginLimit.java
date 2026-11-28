package com.eypasoft.euframe.user.identity.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.utils.RateLimiter;

import java.util.Locale;

/** Web and native password logins consume the same per-address and per-account attempt windows. */
final class PasswordLoginLimit {
    private PasswordLoginLimit() { }

    static void check(RateLimiter limiter, String ip, String account) {
        if (!limiter.tryAcquire("auth:login:ip:" + ip, 15, 60)) throw new BusinessException(429, "登录过于频繁，请稍后再试");
        if (account != null && !account.isBlank() && !limiter.tryAcquire("auth:login:acc:" + account.trim().toLowerCase(Locale.ROOT), 5, 60)) {
            throw new BusinessException(429, "该账号登录尝试过于频繁，请稍后再试");
        }
    }
}
