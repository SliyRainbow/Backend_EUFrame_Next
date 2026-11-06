package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.user.growth.application.UserGrowthService;
import com.eypasoft.euframe.user.ledger.application.UserWalletService;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.utils.AvatarUrlNormalizer;
import com.eypasoft.euframe.common.utils.JwtUtil;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.user.identity.adapter.in.web.dto.LoginRequest;
import com.eypasoft.euframe.user.identity.adapter.in.web.dto.LoginResponse;
import com.eypasoft.euframe.user.identity.adapter.in.web.dto.RegisterRequest;
import com.eypasoft.euframe.user.identity.adapter.out.persistence.User;
import com.eypasoft.euframe.user.identity.adapter.out.persistence.UserRepository;
import org.springframework.beans.BeanUtils;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtUtil jwtUtil;
    private final RuntimeSettingsProvider runtimeSettings;
    private final UserGrowthService userGrowthService;
    private final UserWalletService userWalletService;
    private final RefreshSessionService refreshSessions;
    private final EmailVerificationService emailVerification;

    public AuthService(UserRepository userRepository,
                       PasswordEncoder passwordEncoder,
                       JwtUtil jwtUtil,
                       RuntimeSettingsProvider runtimeSettings,
                       UserGrowthService userGrowthService,
                       UserWalletService userWalletService,
                       RefreshSessionService refreshSessions,
                       EmailVerificationService emailVerification) {
        this.userRepository = userRepository;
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
    public void sendRegistrationCode(String email) {
        if (!runtimeSettings.allowRegistration()) throw new BusinessException(400, "auth.registration_disabled", "当前已关闭新用户注册");
        if (!runtimeSettings.requireEmailVerification()) throw new BusinessException("当前注册不需要验证邮箱");
        validateEmail(email);
        if (userRepository.existsByEmail(email)) throw new BusinessException("该邮箱已被注册");
        emailVerification.send(EmailVerificationPurpose.REGISTER, email, null, null);
    }

    /** 注册账号、钱包、成长记录及注册奖励，任一写入失败均回滚。 */
    @Transactional
    public RegisteredAccount register(RegisterRequest req) {
        if (!runtimeSettings.allowRegistration()) throw new BusinessException(400, "auth.registration_disabled", "当前已关闭新用户注册");
        // 基础格式校验：用户名 / 邮箱
        validateUsername(req.getUsername());
        validateEmail(req.getEmail());
        String nickname = req.getNickname() == null ? "" : req.getNickname().strip();
        if (nickname.length() > 30) throw new BusinessException("昵称不能超过 30 个字符");
        // 密码强度：长度 ≥8 + 含字母 + 含数字 + 不等于用户名
        PasswordPolicy.requireAcceptable(req.getPassword(), req.getUsername());

        if (userRepository.existsByUsername(req.getUsername())) {
            throw new BusinessException("用户名已存在，请换一个试试");
        }
        if (userRepository.existsByEmail(req.getEmail())) {
            throw new BusinessException("该邮箱已被注册");
        }
        // 验证码最后核对：用户名被占这类可以改了重交的错误不会白白用掉它；后面写入失败回滚时它也恢复可用
        if (runtimeSettings.requireEmailVerification()) {
            if (!emailVerification.mailAvailable()) throw new BusinessException(503, "注册暂时不可用：邮件服务没有配置好，请联系管理员");
            emailVerification.consume(EmailVerificationPurpose.REGISTER, req.getEmail(), null, req.getCode());
        }

        User user = new User();
        user.setUsername(req.getUsername());
        user.setEmail(req.getEmail());
        user.setNickname(nickname.isEmpty() ? "User_" + req.getUsername() : nickname);
        user.setPassword(passwordEncoder.encode(req.getPassword()));
        String defaultAvatar = runtimeSettings.defaultAvatarUrl();
        if (defaultAvatar != null && !defaultAvatar.isBlank()) {
            user.setAvatar(AvatarUrlNormalizer.normalizeForWrite(defaultAvatar));
        }

        // 1. 保存新用户
        User savedUser;
        try {
            savedUser = userRepository.saveAndFlush(user);
        } catch (DataIntegrityViolationException exception) {
            throw new BusinessException(409, "用户名或邮箱已被占用");
        }

        // Identity, ledger and growth accounts are provisioned in the same transaction.
        // Registration is never visible with a missing wallet or growth account.
        userWalletService.initializeAccount(savedUser.getId());
        userGrowthService.initializeAccount(savedUser.getId());

        // 注册与注册奖励处于同一事务：任何一侧失败都整体回滚，避免注册成功却漏发奖励。
        userGrowthService.executeTask(savedUser.getId(), "REGISTER");

        return new RegisteredAccount(
                savedUser.getId(),
                savedUser.getUsername(),
                savedUser.getNickname(),
                AvatarUrlNormalizer.normalizeForResponse(savedUser.getAvatar())
        );
    }

    /** 校验凭据，在同一事务中处理登录奖励并创建刷新会话，返回仅供控制器写 Cookie 的凭据。 */
    @Transactional
    public LoginResult login(LoginRequest req) {
        // 1. 查找用户
        User user = userRepository.findByEmail(req.getAccount()).orElse(null);
        if (user == null) {
            user = userRepository.findByUsername(req.getAccount()).orElse(null);
        }

        // 2. 校验密码——把"账号不存在"和"密码错误"合并成同一条消息，
        //    避免攻击者通过错误文案差异枚举有效用户名。
        //    user==null 时仍调一次 passwordEncoder.matches 走 dummy hash，把分支
        //    时间差也削平（基本的 timing-attack 防御）。
        boolean passwordOk = user != null
                && passwordEncoder.matches(req.getPassword(), user.getPassword());
        if (user == null) {
            // 用一个固定的 BCrypt hash 占位，让响应时间和真实校验对齐
            passwordEncoder.matches(req.getPassword(),
                    "$2a$10$0000000000000000000000.0000000000000000000000000000000000000");
        }
        if (!passwordOk) {
            throw new BusinessException(400, "auth.invalid_credentials", "账号或密码错误");
        }

        if (user.getStatus() != 1) {
            throw new BusinessException(400, "auth.account_disabled", "账号已被封禁，请联系管理员");
        }

        if (passwordEncoder.upgradeEncoding(user.getPassword())) {
            user.setPassword(passwordEncoder.encode(req.getPassword()));
            user.bumpTokenVersion();
            userRepository.saveAndFlush(user);
        }

        // 成长模块按用户、任务和业务日期保证每日登录奖励幂等。
        userGrowthService.executeTask(user.getId(), "DAILY_LOGIN");

        // 使用当前事务内的账号状态签发会话。
        User updatedUser = userRepository.findById(user.getId()).orElse(user);

        // 访问令牌绑定本次刷新会话的 ID，撤销会话后访问令牌也随之失效。
        var refresh = refreshSessions.openSession(updatedUser.getId(), tokenVersion(updatedUser));
        String token = jwtUtil.generateToken(updatedUser.getId(), tokenVersion(updatedUser), refresh.sessionId());

        // 6. 构建浏览器可见的用户响应。长期 token 只保留在内部结果中，
        // controller 用它设置 HttpOnly cookie，绝不序列化进 JSON body。
        LoginResponse resp = new LoginResponse();
        BeanUtils.copyProperties(updatedUser, resp);
        resp.setAvatar(AvatarUrlNormalizer.normalizeForResponse(updatedUser.getAvatar()));

        return new LoginResult(token, resp, refresh);
    }

    // 用户名与邮箱的格式；密码强度由注册、改密和找回密码共用的 PasswordPolicy 校验。

    private static final java.util.regex.Pattern USERNAME_RE = java.util.regex.Pattern.compile("^[A-Za-z0-9_\\-]{3,30}$");
    private static final java.util.regex.Pattern EMAIL_RE = java.util.regex.Pattern.compile("^[\\w.+-]+@[\\w-]+(?:\\.[\\w-]+)+$");

    private void validateUsername(String username) {
        if (username == null || !USERNAME_RE.matcher(username).matches()) {
            throw new BusinessException("用户名仅支持字母、数字、下划线、短横线，长度 3–30");
        }
    }

    private void validateEmail(String email) {
        if (email == null || email.length() > 100 || !EMAIL_RE.matcher(email).matches()) {
            throw new BusinessException("邮箱格式不正确");
        }
    }

    private static long tokenVersion(User user) {
        return user.getTokenVersion() == null ? 0L : user.getTokenVersion();
    }

    public record RegisteredAccount(Long id, String username, String nickname, String avatar) {
    }
}
