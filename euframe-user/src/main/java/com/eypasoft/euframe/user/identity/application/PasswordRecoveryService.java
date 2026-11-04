package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.utils.TokenBlacklistService;
import com.eypasoft.euframe.user.identity.application.port.out.AccountCredentialStore;
import com.eypasoft.euframe.user.identity.application.port.out.AccountCredentialStore.Account;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 忘了密码：往账号绑定的邮箱发验证码，凭验证码设新密码。设好之后所有已登录的地方都要重新登录。
 *
 * <p>发码时不说这个邮箱有没有注册：没注册、账号被封时什么也不发，回应照样是「已发送」，限流也照样算。</p>
 */
@Service
public class PasswordRecoveryService {

    private final AccountCredentialStore accounts;
    private final PasswordEncoder passwords;
    private final EmailVerificationService verification;
    private final TokenBlacklistService tokenBlacklist;
    private final long jwtMaxLifeMs;

    public PasswordRecoveryService(
            AccountCredentialStore accounts,
            PasswordEncoder passwords,
            EmailVerificationService verification,
            TokenBlacklistService tokenBlacklist,
            @Value("${jwt.expiration}") long jwtMaxLifeMs
    ) {
        this.accounts = accounts;
        this.passwords = passwords;
        this.verification = verification;
        this.tokenBlacklist = tokenBlacklist;
        this.jwtMaxLifeMs = jwtMaxLifeMs;
    }

    /** 不在事务里：查完账号就结束读取，等 SMTP 服务器时不占数据库连接 */
    public void sendCode(String email) {
        if (!verification.mailAvailable()) throw new BusinessException(503, "找回密码暂不可用，请联系管理员");
        verification.reserve(EmailVerificationPurpose.RESET_PASSWORD, email);
        accounts.findActiveByEmail(email).ifPresent(account -> verification.deliver(
                EmailVerificationPurpose.RESET_PASSWORD, email, account.id(), account.username()));
    }

    @Transactional
    public void reset(String email, String code, String newPassword) {
        // 邮箱没注册与验证码不对说同一句话，免得这一步被拿来试探邮箱
        Account account = accounts.findActiveByEmail(email)
                .orElseThrow(() -> new BusinessException("验证码已失效，请重新获取"));
        // 先查密码强度：弱密码被拒时验证码还能接着用
        PasswordPolicy.requireAcceptable(newPassword, account.username());
        verification.consume(EmailVerificationPurpose.RESET_PASSWORD, email, account.id(), code);
        accounts.replacePassword(account.id(), passwords.encode(newPassword));
        // 与修改密码一样：改密前签发的令牌全部作废，其它设备上的登录一并退出
        tokenBlacklist.revokeUserBefore(account.id(), jwtMaxLifeMs);
    }
}
