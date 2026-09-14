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
import org.springframework.beans.BeanUtils; // 引入 BeanUtils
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

    public AuthService(UserRepository userRepository,
                       PasswordEncoder passwordEncoder,
                       JwtUtil jwtUtil,
                       RuntimeSettingsProvider runtimeSettings,
                       UserGrowthService userGrowthService,
                       UserWalletService userWalletService,
                       RefreshSessionService refreshSessions) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtUtil = jwtUtil;
        this.runtimeSettings = runtimeSettings;
        this.userGrowthService = userGrowthService;
        this.userWalletService = userWalletService;
        this.refreshSessions = refreshSessions;
    }

    /**
     * 用户注册
     */
    @Transactional // 加上事务，确保用户保存和任务触发的一致性
    public RegisteredAccount register(RegisterRequest req) {
        if (!runtimeSettings.allowRegistration()) throw new BusinessException("当前已关闭新用户注册");
        // 基础格式校验：用户名 / 邮箱
        validateUsername(req.getUsername());
        validateEmail(req.getEmail());
        // 密码强度：长度 ≥8 + 含字母 + 含数字 + 不等于用户名
        validatePassword(req.getPassword(), req.getUsername());

        if (userRepository.existsByUsername(req.getUsername())) {
            throw new BusinessException("用户名已存在，请换一个试试");
        }
        if (userRepository.existsByEmail(req.getEmail())) {
            throw new BusinessException("该邮箱已被注册");
        }

        User user = new User();
        user.setUsername(req.getUsername());
        user.setEmail(req.getEmail());
        user.setNickname("User_" + req.getUsername());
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

    /**
     * 用户登录
     */
    @Transactional // 建议加上事务，因为每日登录任务会写数据库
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
            throw new BusinessException("账号或密码错误");
        }

        if (user.getStatus() != 1) {
            throw new BusinessException("账号已被封禁，请联系管理员");
        }

        if (passwordEncoder.upgradeEncoding(user.getPassword())) {
            user.setPassword(passwordEncoder.encode(req.getPassword()));
            user.bumpTokenVersion();
            userRepository.saveAndFlush(user);
        }

        // 3. 【核心】触发每日登录任务
        // 每天第一次登录会加分，后续登录 service 内部会拦截，不会重复加分
        userGrowthService.executeTask(user.getId(), "DAILY_LOGIN");

        // 4. 【关键】重新获取最新用户数据 (包含刚加的积分)
        User updatedUser = userRepository.findById(user.getId()).orElse(user);

        // 5. 生成 Token + 打开会话（B6：登录即签发刷新令牌，与登录同事务）
        String token = jwtUtil.generateToken(updatedUser.getId(), tokenVersion(updatedUser));

        // 6. 构建浏览器可见的用户响应。长期 token 只保留在内部结果中，
        // controller 用它设置 HttpOnly cookie，绝不序列化进 JSON body。
        LoginResponse resp = new LoginResponse();
        BeanUtils.copyProperties(updatedUser, resp);
        resp.setAvatar(AvatarUrlNormalizer.normalizeForResponse(updatedUser.getAvatar()));

        return new LoginResult(token, resp,
                refreshSessions.openSession(updatedUser.getId(), tokenVersion(updatedUser)));
    }

    /**
     * 刷新端点取当前 token_version：先按刷新令牌 selector 查会话归属用户，
     * 再读该用户当前 token_version。selector 不存在或用户已删除时返回 0，
     * 由 RefreshSessionService 的版本比对拒绝刷新。
     */
    @Transactional(readOnly = true)
    public long currentTokenVersionForRefresh(String presentedRefreshToken) {
        int dot = presentedRefreshToken.indexOf('.');
        if (dot <= 0) return 0L;
        Long userId = refreshSessions.userIdOfSelector(presentedRefreshToken.substring(0, dot));
        if (userId == null) return 0L;
        return userRepository.findById(userId)
                .map(user -> user.getTokenVersion() == null ? 0L : user.getTokenVersion())
                .orElse(0L);
    }

    // ==================== 输入校验 ====================
    // 这些规则故意写得相对宽松（避免误伤老用户），但能挡住空字符串、纯数字密码、密码同用户名等
    // 最常见的低强度账号。前端表单也会校验一遍，这里是 server-side 二次校验防绕过。

    private static final java.util.regex.Pattern USERNAME_RE = java.util.regex.Pattern.compile("^[A-Za-z0-9_]{3,32}$");
    private static final java.util.regex.Pattern EMAIL_RE = java.util.regex.Pattern.compile("^[\\w.+-]+@[\\w-]+(?:\\.[\\w-]+)+$");

    private void validateUsername(String username) {
        if (username == null || !USERNAME_RE.matcher(username).matches()) {
            throw new BusinessException("用户名仅支持字母 / 数字 / 下划线，长度 3–32");
        }
    }

    private void validateEmail(String email) {
        if (email == null || email.length() > 100 || !EMAIL_RE.matcher(email).matches()) {
            throw new BusinessException("邮箱格式不正确");
        }
    }

    private void validatePassword(String password, String username) {
        if (password == null || password.length() < 8) {
            throw new BusinessException("密码至少 8 位");
        }
        if (password.length() > 64) {
            throw new BusinessException("密码长度不超过 64 位");
        }
        boolean hasLetter = false, hasDigit = false;
        for (int i = 0; i < password.length(); i++) {
            char c = password.charAt(i);
            if (Character.isLetter(c)) hasLetter = true;
            else if (Character.isDigit(c)) hasDigit = true;
        }
        if (!hasLetter || !hasDigit) {
            throw new BusinessException("密码必须同时包含字母和数字");
        }
        if (username != null && password.equalsIgnoreCase(username)) {
            throw new BusinessException("密码不能与用户名相同");
        }
    }

    private static long tokenVersion(User user) {
        return user.getTokenVersion() == null ? 0L : user.getTokenVersion();
    }

    public record RegisteredAccount(Long id, String username, String nickname, String avatar) {
    }
}
