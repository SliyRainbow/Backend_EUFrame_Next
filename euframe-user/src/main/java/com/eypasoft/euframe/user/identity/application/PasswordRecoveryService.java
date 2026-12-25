package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.security.TokenBlacklistService;
import com.eypasoft.euframe.user.identity.application.port.out.AccountCredentialStore;
import com.eypasoft.euframe.user.identity.application.port.out.AccountCredentialStore.Account;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/**
 * 密码找回用例编排服务。
 */
@Service
public class PasswordRecoveryService {

    private final AccountCredentialStore accounts;
    private final PasswordEncoder passwords;
    private final EmailVerificationService verification;
    private final TokenBlacklistService tokenBlacklist;
    private final long jwtMaxLifeMs;
    private final RuntimeSettingsProvider runtimeSettings;

    public PasswordRecoveryService(
            AccountCredentialStore accounts,
            PasswordEncoder passwords,
            EmailVerificationService verification,
            TokenBlacklistService tokenBlacklist,
            long jwtMaxLifeMs
    ) {
        this(accounts, passwords, verification, tokenBlacklist, jwtMaxLifeMs, RuntimeSettingsProvider.DEFAULTS);
    }

    @Autowired
    public PasswordRecoveryService(
            AccountCredentialStore accounts,
            PasswordEncoder passwords,
            EmailVerificationService verification,
            TokenBlacklistService tokenBlacklist,
            @Value("${jwt.expiration}") long jwtMaxLifeMs,
            RuntimeSettingsProvider runtimeSettings
    ) {
        this.accounts = accounts;
        this.passwords = passwords;
        this.verification = verification;
        this.tokenBlacklist = tokenBlacklist;
        this.jwtMaxLifeMs = jwtMaxLifeMs;
        this.runtimeSettings = runtimeSettings == null ? RuntimeSettingsProvider.DEFAULTS : runtimeSettings;
    }

    public void sendCode(String email) {
        if (!verification.mailAvailable()) throw new BusinessException(503, "找回密码暂不可用，请联系管理员");
        verification.reserve(EmailVerificationPurpose.RESET_PASSWORD, email);
        accounts.findActiveByEmail(email).ifPresent(account -> verification.deliver(
                EmailVerificationPurpose.RESET_PASSWORD, email, account.id(), account.username()));
    }

    /**
     * 校验找回密码验证码并重置登录密码。
     *
     * <p>验证码核销、BCrypt 哈希计算及提交后的 Redis 吊销均置于数据库事务之外，仅在实际密码落库时开启短写事务。</p>
     */
    public void reset(String email, String code, String newPassword) {
        Account account = accounts.findActiveByEmail(email)
                .orElseThrow(() -> new BusinessException("验证码已失效，请重新获取"));
        PasswordPolicy.requireAcceptable(newPassword, account.username(), runtimeSettings.passwordMinLength());
        verification.consume(EmailVerificationPurpose.RESET_PASSWORD, email, account.id(), code);
        String encoded = passwords.encode(newPassword);
        accounts.replacePassword(account.id(), encoded);
        tokenBlacklist.revokeUserBefore(account.id(), jwtMaxLifeMs);
    }
}
