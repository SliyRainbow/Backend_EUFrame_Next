package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.common.utils.AvatarUrlNormalizer;
import com.eypasoft.euframe.common.utils.JwtUtil;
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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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

    public AuthService(IdentityAccountPersistencePort accounts,
                       PasswordEncoder passwordEncoder,
                       JwtUtil jwtUtil,
                       RuntimeSettingsProvider runtimeSettings,
                       UserGrowthUseCase userGrowthService,
                       UserWalletService userWalletService,
                       RefreshSessionUseCase refreshSessions,
                       EmailVerificationService emailVerification) {
        this.accounts = accounts;
        this.passwordEncoder = passwordEncoder;
        this.jwtUtil = jwtUtil;
        this.runtimeSettings = runtimeSettings;
        this.userGrowthService = userGrowthService;
        this.userWalletService = userWalletService;
        this.refreshSessions = refreshSessions;
        this.emailVerification = emailVerification;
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

    /** 注册账号、钱包、成长记录及注册奖励，任一写入失败均回滚。 */
    @Transactional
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
        // Consume verification only after recoverable validation failures have been excluded.
        if (runtimeSettings.requireEmailVerification()) {
            if (!emailVerification.mailAvailable()) throw new BusinessException(503, "注册暂时不可用：邮件服务没有配置好，请联系管理员");
            emailVerification.consume(EmailVerificationPurpose.REGISTER, req.email(), null, req.code());
        }

        IdentityAccount user = new IdentityAccount();
        user.setUsername(req.username());
        user.setEmail(req.email());
        user.setNickname(nickname.isEmpty() ? "User_" + req.username() : nickname);
        user.setPassword(passwordEncoder.encode(req.password()));
        String configuredRole = runtimeSettings.defaultRole();
        user.setRole("EDITOR".equals(configuredRole) ? "EDITOR" : "USER");
        String defaultAvatar = runtimeSettings.defaultAvatarUrl();
        if (defaultAvatar != null && !defaultAvatar.isBlank()) {
            user.setAvatar(AvatarUrlNormalizer.normalizeForWrite(defaultAvatar));
        }

        IdentityAccount savedUser;
        try {
            savedUser = accounts.save(user);
        } catch (DataIntegrityViolationException exception) {
            throw new BusinessException(409, "用户名或邮箱已被占用");
        }

        // Identity, ledger and growth accounts are provisioned in the same transaction.
        // Registration is never visible with a missing wallet or growth account.
        userWalletService.initializeAccount(savedUser.getId());
        userGrowthService.initializeAccount(savedUser.getId());

        userGrowthService.executeTask(savedUser.getId(), "REGISTER");

        return AccountSummary.from(savedUser);
    }

    /** 校验凭据，在同一事务中处理登录奖励并创建刷新会话，返回仅供控制器写 Cookie 的凭据。 */
    @Transactional
    @Override
    public LoginResult login(PasswordLoginCommand req) {
        return authenticate(req, SessionChannel.WEB);
    }

    @Override
    @Transactional
    public LoginResult loginNative(PasswordLoginCommand req) {
        return authenticate(req, SessionChannel.NATIVE);
    }

    private LoginResult authenticate(PasswordLoginCommand req, SessionChannel channel) {
        IdentityAccount user = accounts.lockByLogin(req.account()).orElse(null);

        // Missing accounts and incorrect passwords share the same public failure.
        boolean passwordOk = user != null
                && passwordEncoder.matches(req.password(), user.getPassword());
        if (user == null) {
            // 用一个固定的 BCrypt hash 占位，让响应时间和真实校验对齐
            passwordEncoder.matches(req.password(),
                    "$2a$10$0000000000000000000000.0000000000000000000000000000000000000");
        }
        if (!passwordOk) {
            throw new BusinessException(401, "auth.invalid_credentials", "账号或密码错误");
        }

        if (user.getStatus() != 1) {
            throw new BusinessException(403, "auth.account_disabled", "账号已被封禁，请联系管理员");
        }

        if (passwordEncoder.upgradeEncoding(user.getPassword())) {
            user.setPassword(passwordEncoder.encode(req.password()));
            user.bumpTokenVersion();
            accounts.save(user);
        }

        // 成长模块按用户、任务和业务日期保证每日登录奖励幂等。
        userGrowthService.executeTask(user.getId(), "DAILY_LOGIN");

        // 使用当前事务内的账号状态签发会话。
        IdentityAccount updatedUser = accounts.findById(user.getId()).orElse(user);

        // 访问令牌绑定本次刷新会话的 ID，撤销会话后访问令牌也随之失效。
        long version = tokenVersion(updatedUser);
        long userId = updatedUser.getId();
        var refresh = refreshSessions.openSession(userId, version, channel);
        String token = channel == SessionChannel.NATIVE ? jwtUtil.generateNativeToken(userId, version, refresh.sessionId())
                : jwtUtil.generateToken(userId, version, refresh.sessionId());

        return new LoginResult(token, AccountSummary.from(updatedUser), refresh);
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
