package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.common.utils.AvatarUrlNormalizer;
import com.eypasoft.euframe.security.JwtUtil;
import com.eypasoft.euframe.user.growth.application.port.in.UserGrowthUseCase;
import com.eypasoft.euframe.user.identity.application.command.PasswordLoginCommand;
import com.eypasoft.euframe.user.identity.application.command.RegisterAccountCommand;
import com.eypasoft.euframe.user.identity.application.port.in.AuthenticationUseCase;
import com.eypasoft.euframe.user.identity.application.port.in.RefreshSessionUseCase;
import com.eypasoft.euframe.user.identity.application.port.out.IdentityAccountPersistencePort;
import com.eypasoft.euframe.user.identity.application.query.AccountSummary;
import com.eypasoft.euframe.user.identity.domain.IdentityAccount;
import com.eypasoft.euframe.user.identity.domain.SessionChannel;
import com.eypasoft.euframe.user.ledger.application.UserWalletService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

@Service
public class AuthService implements AuthenticationUseCase {
    private final IdentityAccountPersistencePort accounts;
    private final PasswordEncoder passwordEncoder;
    private final JwtUtil jwtUtil;
    private final RuntimeSettingsProvider runtimeSettings;
    private final UserGrowthUseCase userGrowthService;
    private final UserWalletService userWalletService;
    private final RefreshSessionUseCase refreshSessions;
    private final EmailVerificationService emailVerification;
    private final TransactionOperations transactions;

    public AuthService(IdentityAccountPersistencePort accounts,
                       PasswordEncoder passwordEncoder,
                       JwtUtil jwtUtil,
                       RuntimeSettingsProvider runtimeSettings,
                       UserGrowthUseCase userGrowthService,
                       UserWalletService userWalletService,
                       RefreshSessionUseCase refreshSessions,
                       EmailVerificationService emailVerification) {
        this(accounts, passwordEncoder, jwtUtil, runtimeSettings, userGrowthService, userWalletService,
                refreshSessions, emailVerification, TransactionOperations.withoutTransaction());
    }

    @Autowired
    public AuthService(IdentityAccountPersistencePort accounts,
                       PasswordEncoder passwordEncoder,
                       JwtUtil jwtUtil,
                       RuntimeSettingsProvider runtimeSettings,
                       UserGrowthUseCase userGrowthService,
                       UserWalletService userWalletService,
                       RefreshSessionUseCase refreshSessions,
                       EmailVerificationService emailVerification,
                       TransactionOperations transactions) {
        this.accounts = accounts;
        this.passwordEncoder = passwordEncoder;
        this.jwtUtil = jwtUtil;
        this.runtimeSettings = runtimeSettings;
        this.userGrowthService = userGrowthService;
        this.userWalletService = userWalletService;
        this.refreshSessions = refreshSessions;
        this.emailVerification = emailVerification;
        this.transactions = transactions == null ? TransactionOperations.withoutTransaction() : transactions;
    }

    /**
     * 注册前发邮箱验证码：只在后台要求注册验证邮箱时开放。邮箱已注册就直说——
     * 注册本身也会这样提示，这里藏着不说挡不住枚举，只会让人白等一封收不到的信。
     */
    @Override
    public void sendRegistrationCode(String email) {
        if (!runtimeSettings.allowRegistration()) throw new BusinessException(400, "auth.registration_disabled", "当前已关闭新用户注册");
        if (!runtimeSettings.requireEmailVerification()) throw new BusinessException("当前注册不需要验证邮箱");
        validateEmail(email);
        if (accounts.existsByEmail(email)) throw new BusinessException("该邮箱已被注册");
        emailVerification.send(EmailVerificationPurpose.REGISTER, email, null, null);
    }

    /** 校验注册参数、邮箱验证码与哈希计算于事务外执行，仅在实际落库初始化账号、钱包与成长记录时开启原子事务。 */
    @Override
    public AccountSummary register(RegisterAccountCommand req) {
        if (!runtimeSettings.allowRegistration()) throw new BusinessException(400, "auth.registration_disabled", "当前已关闭新用户注册");
        validateUsername(req.username());
        validateEmail(req.email());
        String nickname = req.nickname() == null ? "" : req.nickname().strip();
        if (nickname.length() > 30) throw new BusinessException("昵称不能超过 30 个字符");
        var matcher = com.eypasoft.euframe.common.utils.SensitiveWordMatcher.of(runtimeSettings);
        matcher.requireClean(req.username(), "用户名");
        if (!nickname.isEmpty()) {
            matcher.requireClean(nickname, "昵称");
        }
        PasswordPolicy.requireAcceptable(req.password(), req.username(), runtimeSettings.passwordMinLength());

        if (accounts.existsByUsername(req.username())) {
            throw new BusinessException("用户名已存在，请换一个试试");
        }
        if (accounts.existsByEmail(req.email())) {
            throw new BusinessException("该邮箱已被注册");
        }
        if (runtimeSettings.requireEmailVerification()) {
            if (!emailVerification.mailAvailable()) throw new BusinessException(503, "注册暂时不可用：邮件服务没有配置好，请联系管理员");
            emailVerification.consume(EmailVerificationPurpose.REGISTER, req.email(), null, req.code());
        }

        String encodedPassword = passwordEncoder.encode(req.password());
        String configuredRole = runtimeSettings.defaultRole();
        String defaultAvatar = runtimeSettings.defaultAvatarUrl();
        String normalizedAvatar = defaultAvatar != null && !defaultAvatar.isBlank()
                ? AvatarUrlNormalizer.normalizeForWrite(defaultAvatar)
                : null;

        return transactions.execute(tx -> {
            IdentityAccount user = new IdentityAccount();
            user.setUsername(req.username());
            user.setEmail(req.email());
            user.setNickname(nickname.isEmpty() ? "User_" + req.username() : nickname);
            user.setPassword(encodedPassword);
            user.setRole("EDITOR".equals(configuredRole) ? "EDITOR" : "USER");
            if (normalizedAvatar != null) {
                user.setAvatar(normalizedAvatar);
            }

            IdentityAccount savedUser;
            try {
                savedUser = accounts.save(user);
            } catch (DataIntegrityViolationException exception) {
                throw new BusinessException(409, "用户名或邮箱已被占用");
            }

            userWalletService.initializeAccount(savedUser.getId());
            userGrowthService.initializeAccount(savedUser.getId());
            userGrowthService.executeTask(savedUser.getId(), "REGISTER");

            return AccountSummary.from(savedUser);
        });
    }

    /** 在事务外执行密码哈希校验，仅在凭据验证通过后开启短写事务处理编码升级、每日奖励与刷新会话签发。 */
    @Override
    public LoginResult login(PasswordLoginCommand req) {
        return authenticate(req);
    }

    private LoginResult authenticate(PasswordLoginCommand req) {
        IdentityAccount candidate = accounts.findByLogin(req.account()).orElse(null);

        boolean passwordOk = candidate != null
                && passwordEncoder.matches(req.password(), candidate.getPassword());
        if (candidate == null) {
            passwordEncoder.matches(req.password(),
                    "$2a$10$0000000000000000000000.0000000000000000000000000000000000000");
        }
        if (!passwordOk) {
            throw new BusinessException(401, "auth.invalid_credentials", "账号或密码错误");
        }
        if (candidate.getStatus() != 1) {
            throw new BusinessException(403, "auth.account_disabled", "账号已被封禁，请联系管理员");
        }

        final String upgradedHash = passwordEncoder.upgradeEncoding(candidate.getPassword())
                ? passwordEncoder.encode(req.password())
                : null;
        final String verifiedHash = candidate.getPassword();

        return transactions.execute(tx -> {
            IdentityAccount user = accounts.lockById(candidate.getId())
                    .or(() -> accounts.lockByLogin(req.account()))
                    .orElseThrow(() -> new BusinessException(401, "auth.invalid_credentials", "账号或密码错误"));
            if (!java.util.Objects.equals(verifiedHash, user.getPassword())) {
                throw new BusinessException(401, "auth.invalid_credentials", "账号或密码错误");
            }
            if (user.getStatus() != 1) {
                throw new BusinessException(403, "auth.account_disabled", "账号已被封禁，请联系管理员");
            }
            if (upgradedHash != null) {
                user.setPassword(upgradedHash);
                user.bumpTokenVersion();
                accounts.save(user);
            }

            userGrowthService.executeTask(user.getId(), "DAILY_LOGIN");
            IdentityAccount updatedUser = accounts.findById(user.getId()).orElse(user);

            long version = tokenVersion(updatedUser);
            long userId = updatedUser.getId();
            var refresh = refreshSessions.openSession(userId, version, SessionChannel.WEB);
            String token = jwtUtil.generateToken(userId, version, refresh.sessionId());
            return new LoginResult(token, AccountSummary.from(updatedUser), refresh);
        });
    }

    // 用户名与邮箱的格式；密码强度由注册、改密和找回密码共用的 PasswordPolicy 校验。

    private static final java.util.regex.Pattern USERNAME_CHARS = java.util.regex.Pattern.compile("^[A-Za-z0-9_\\-]+$");
    private static final java.util.regex.Pattern EMAIL_RE = java.util.regex.Pattern.compile("^[\\w.+-]+@[\\w-]+(?:\\.[\\w-]+)+$");

    private void validateUsername(String username) {
        int minLength = Math.max(3, Math.min(20, runtimeSettings.usernameMinLength()));
        if (username == null || username.length() < minLength || username.length() > 30
                || !USERNAME_CHARS.matcher(username).matches()) {
            throw new BusinessException("用户名仅支持字母、数字、下划线、短横线，长度 " + minLength + "–30");
        }
    }

    private void validateEmail(String email) {
        if (email == null || email.length() > 100 || !EMAIL_RE.matcher(email).matches()) {
            throw new BusinessException("邮箱格式不正确");
        }
    }

    private static long tokenVersion(IdentityAccount user) {
        return user.getTokenVersion() == null ? 0L : user.getTokenVersion();
    }

}
