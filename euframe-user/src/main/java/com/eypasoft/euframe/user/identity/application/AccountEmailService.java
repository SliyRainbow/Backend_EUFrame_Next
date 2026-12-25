package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.user.identity.application.port.out.AccountCredentialStore;
import com.eypasoft.euframe.user.identity.application.port.out.AccountCredentialStore.Account;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.util.regex.Pattern;

/**
 * 更换账号邮箱：验证码发到新地址，证明新邮箱是本人的；换的时候还要输当前密码。
 *
 * <p>邮箱能用来找回密码，谁控制了邮箱谁就能拿走账号。只凭一个已登录的会话（比如借来的电脑没退出）
 * 就能把邮箱换成自己的，等于把账号送了出去，所以要当前密码。</p>
 */
@Service
public class AccountEmailService {

    private static final Pattern EMAIL = Pattern.compile("^[\\w.+-]+@[\\w-]+(?:\\.[\\w-]+)+$");
    private static final int MAX_EMAIL_LENGTH = 100;

    private final AccountCredentialStore accounts;
    private final PasswordEncoder passwords;
    private final EmailVerificationService verification;

    public AccountEmailService(AccountCredentialStore accounts, PasswordEncoder passwords, EmailVerificationService verification) {
        this.accounts = accounts;
        this.passwords = passwords;
        this.verification = verification;
    }

    /** 不在事务里：核对完就结束读取，等 SMTP 服务器时不占数据库连接 */
    public void sendCode(long userId, String newEmail) {
        Account account = accounts.findById(userId).orElseThrow(() -> new BusinessException(404, "用户不存在"));
        String email = requireNewEmail(account, newEmail);
        verification.send(EmailVerificationPurpose.CHANGE_EMAIL, email, userId, account.username());
    }

    /**
     * 核对当前密码并消费新邮箱验证码后原子替换邮箱。
     *
     * <p>密码哈希比对与验证码核销均置于数据库写锁之外，避免占用连接池或与验证码失败计数的独立事务产生连接争用。</p>
     *
     * @return 规范化为小写的新邮箱地址
     */
    public String change(long userId, String newEmail, String code, String currentPassword) {
        Account account = accounts.findById(userId).orElseThrow(() -> new BusinessException(404, "用户不存在"));
        if (currentPassword == null || !passwords.matches(currentPassword, account.passwordHash())) {
            throw new BusinessException("当前密码不正确");
        }
        String email = requireNewEmail(account, newEmail);
        verification.consume(EmailVerificationPurpose.CHANGE_EMAIL, email, userId, code);
        if (!accounts.replaceEmail(userId, email)) throw new BusinessException(409, "该邮箱已被注册");
        return email;
    }

    private String requireNewEmail(Account account, String newEmail) {
        String email = EmailVerificationService.normalize(newEmail);
        if (email.length() > MAX_EMAIL_LENGTH || !EMAIL.matcher(email).matches()) throw new BusinessException("邮箱格式不正确");
        if (account.email() != null && email.equalsIgnoreCase(account.email().trim())) {
            throw new BusinessException("新邮箱与当前邮箱相同");
        }
        if (accounts.emailTaken(email)) throw new BusinessException(409, "该邮箱已被注册");
        return email;
    }
}
