package com.eypasoft.euframe.user.service;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.utils.JwtUtil;
import com.eypasoft.euframe.user.dto.LoginRequest;
import com.eypasoft.euframe.user.dto.LoginResponse;
import com.eypasoft.euframe.user.dto.RegisterRequest;
import com.eypasoft.euframe.user.entity.User;
import com.eypasoft.euframe.user.repository.UserRepository;
import org.springframework.beans.BeanUtils; // 引入 BeanUtils
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService implements IUserService {

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JwtUtil jwtUtil;

    // 【新增】注入成长服务，用于触发任务
    @Autowired
    private UserGrowthService userGrowthService;

    /**
     * 用户注册
     */
    @Transactional // 加上事务，确保用户保存和任务触发的一致性
    public User register(RegisterRequest req) {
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

        // 1. 保存新用户
        User savedUser = userRepository.save(user);

        // 2. 【核心】触发注册任务 (加积分/经验)
        // 注意："REGISTER" 必须和你数据库 sys_task_rule 表里的 task_code 一致
        try {
            userGrowthService.executeTask(savedUser.getId(), "REGISTER");
        } catch (Exception e) {
            // 任务触发失败不应影响注册主流程，打印日志即可
            System.err.println("注册任务触发失败: " + e.getMessage());
        }

        // 3. 【关键】重新从数据库获取用户
        // 因为 executeTask 可能修改了 points/experience，我们需要返回最新的数据给前端
        return userRepository.findById(savedUser.getId()).orElse(savedUser);
    }

    /**
     * 用户登录
     */
    @Transactional // 建议加上事务，因为每日登录任务会写数据库
    public LoginResponse login(LoginRequest req) {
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

        // 3. 【核心】触发每日登录任务
        // 每天第一次登录会加分，后续登录 service 内部会拦截，不会重复加分
        try {
            userGrowthService.executeTask(user.getId(), "DAILY_LOGIN");
        } catch (Exception e) {
            System.err.println("登录任务触发失败: " + e.getMessage());
        }

        // 4. 【关键】重新获取最新用户数据 (包含刚加的积分)
        User updatedUser = userRepository.findById(user.getId()).orElse(user);

        // 5. 生成 Token
        String token = jwtUtil.generateToken(updatedUser.getId(), updatedUser.getUsername());

        // 6. 构建返回
        LoginResponse resp = new LoginResponse();

        // 使用 copyProperties 自动复制所有字段 (包括 points, level, experience 等)
        // 前提是 LoginResponse DTO 中有这些字段
        BeanUtils.copyProperties(updatedUser, resp);

        // 单独设置 Token
        resp.setToken(token);

        return resp;
    }

    // --- 接口方法的实现保持不变 ---

    @Override
    public User findByUsername(String username) {
        return userRepository.findByUsername(username).orElse(null);
    }

    @Override
    public User getById(Long id) {
        return userRepository.findById(id).orElse(null);
    }

    @Override
    public boolean isFollowing(Long followerId, Long followingId) {
        return false;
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
}