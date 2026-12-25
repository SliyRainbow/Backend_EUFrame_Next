package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.security.RateLimiter;
import com.eypasoft.euframe.user.api.AccountPasswordVerifier;
import com.eypasoft.euframe.user.identity.application.port.out.AccountCredentialStore;
import com.eypasoft.euframe.user.identity.application.port.out.AccountCredentialStore.Account;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/**
 * 面向跨模块高敏写操作的当前登录密码二次核身服务。
 *
 * <p>校验全程在数据库事务外执行，避免 BCrypt 计算期间占用连接池；同时叠加总请求频率上限
 * （防止持泄露令牌发起 CPU 耗尽攻击）与错误次数锁定（防止在线猜解密码）。</p>
 */
@Service
public class AccountPasswordVerificationService implements AccountPasswordVerifier {

    private static final int MAX_PASSWORD_LENGTH = 64;
    private static final long WINDOW_SECONDS = 3600L;
    private static final int MAX_TOTAL_ATTEMPTS_PER_HOUR = 20;
    private static final int MAX_FAILED_ATTEMPTS_PER_HOUR = 5;

    private final AccountCredentialStore accounts;
    private final PasswordEncoder passwords;
    private final RateLimiter rateLimiter;

    public AccountPasswordVerificationService(
            AccountCredentialStore accounts,
            PasswordEncoder passwords,
            RateLimiter rateLimiter
    ) {
        this.accounts = accounts;
        this.passwords = passwords;
        this.rateLimiter = rateLimiter;
    }

    @Override
    public void verifyCurrentPassword(long userId, String rawPassword) {
        if (userId <= 0) {
            throw new BusinessException(401, "auth.login_required", "请先登录");
        }
        String failKey = "auth:step-up:fail:user:" + userId;
        String totalKey = "auth:step-up:total:user:" + userId;
        if (rateLimiter.isExhausted(failKey, MAX_FAILED_ATTEMPTS_PER_HOUR)
                || !rateLimiter.tryAcquire(totalKey, MAX_TOTAL_ATTEMPTS_PER_HOUR, WINDOW_SECONDS)) {
            throw tooManyAttempts();
        }
        if (rawPassword == null || rawPassword.isBlank() || rawPassword.length() > MAX_PASSWORD_LENGTH) {
            recordFailureAndThrow(failKey);
        }
        Account account = accounts.findById(userId).orElse(null);
        if (account == null || !account.active() || account.passwordHash() == null
                || !passwords.matches(rawPassword, account.passwordHash())) {
            recordFailureAndThrow(failKey);
        }
    }

    private void recordFailureAndThrow(String failKey) {
        if (!rateLimiter.tryAcquire(failKey, MAX_FAILED_ATTEMPTS_PER_HOUR, WINDOW_SECONDS)) {
            throw tooManyAttempts();
        }
        throw new BusinessException(403, "auth.invalid_current_password", "当前登录密码不正确");
    }

    private static BusinessException tooManyAttempts() {
        return new BusinessException(429, "auth.password_verify_rate_limited", "密码验证尝试过于频繁，请稍后再试");
    }
}
