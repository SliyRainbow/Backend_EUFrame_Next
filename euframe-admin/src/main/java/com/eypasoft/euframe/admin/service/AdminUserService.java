package com.eypasoft.euframe.admin.service;

import com.eypasoft.euframe.admin.dto.AdminDTO;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.utils.TokenBlacklistService;
import com.eypasoft.euframe.user.entity.User;
import com.eypasoft.euframe.user.entity.UserTransaction;
import com.eypasoft.euframe.user.repository.UserRepository;
import com.eypasoft.euframe.user.repository.UserTransactionRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

/**
 * 管理后台用户操作服务。
 *
 * 之前 AdminUserController 直接注入 Repository 并把业务逻辑写在 Controller 里——
 * 违反"Controller 只做 HTTP 参数转发、Service 持有业务"的分层原则。
 * 这里把 update / wallet / detail / list 都下沉到 Service，Controller 退化为薄壳。
 *
 * 单点责任：用户管理（角色 / 状态 / 密码 / 资金调整）。
 * 后续如果有用户标签 / 备注 / 风控字段等扩展，落到这里。
 */
@Service
public class AdminUserService {

    /** 状态常量定义 (对应 User 实体中的 Integer status) */
    private static final int STATUS_ACTIVE = 1;
    private static final int STATUS_BANNED = 0;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private UserTransactionRepository transactionRepository;

    @Autowired
    private TokenBlacklistService tokenBlacklist;

    /** JWT 最长寿命，作为 user-cutoff TTL；与 JwtUtil 的 expirationTime 对齐 */
    @Value("${jwt.expiration}")
    private long jwtMaxLifeMs;

    private final PasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    public Page<AdminDTO.AdminUserView> getUserList(String keyword, int page, int size) {
        PageRequest pageRequest = PageRequest.of(page - 1, size, Sort.by("id").descending());
        // TODO: keyword 搜索待补 UserRepository.findByUsernameContaining
        Page<User> list = userRepository.findAll(pageRequest);
        return list.map(AdminDTO.AdminUserView::from);
    }

    public AdminDTO.AdminUserView getUserDetail(Long id) {
        User user = userRepository.findById(id).orElse(null);
        if (user == null) throw new BusinessException("用户不存在");
        return AdminDTO.AdminUserView.from(user);
    }

    @Transactional
    public void updateUser(Long id, AdminDTO.UserUpdateReq req) {
        User user = userRepository.findById(id).orElse(null);
        if (user == null) throw new BusinessException("用户不存在");

        if (req.getUsername() != null && !req.getUsername().isEmpty()) {
            user.setUsername(req.getUsername());
        }
        if (req.getRole() != null && !req.getRole().isEmpty()) {
            user.setRole(req.getRole());
        }
        if (req.getStatus() != null) {
            if ("ACTIVE".equalsIgnoreCase(req.getStatus())) {
                user.setStatus(STATUS_ACTIVE);
            } else if ("BANNED".equalsIgnoreCase(req.getStatus())) {
                user.setStatus(STATUS_BANNED);
            }
        }
        boolean passwordChanged = false;
        if (req.getPassword() != null && !req.getPassword().trim().isEmpty()) {
            user.setPassword(passwordEncoder.encode(req.getPassword()));
            passwordChanged = true;
        }
        userRepository.save(user);

        // 改密 / 封号都需要把该用户已签发的 token 全部吊销，否则被踢下线的端仍能访问。
        boolean banned = req.getStatus() != null && "BANNED".equalsIgnoreCase(req.getStatus());
        if (passwordChanged || banned) {
            tokenBlacklist.revokeUserBefore(user.getId(), jwtMaxLifeMs);
        }
    }

    @Transactional
    public void updateWallet(Long id, AdminDTO.WalletUpdateReq req) {
        User user = userRepository.findById(id).orElse(null);
        if (user == null) throw new BusinessException("用户不存在");

        String reason = req.getReason() != null && !req.getReason().isBlank()
                ? req.getReason()
                : "管理员手动调整";

        // 余额：BigDecimal 直接赋值，不走 Double 中转避免精度损失；
        //      同时写入 UserTransaction 流水（description 标记 ADMIN_ADJUST）供审计。
        if (req.getBalance() != null) {
            BigDecimal oldBalance = user.getBalance() != null ? user.getBalance() : BigDecimal.ZERO;
            BigDecimal newBalance = req.getBalance();
            BigDecimal delta = newBalance.subtract(oldBalance);
            user.setBalance(newBalance);

            UserTransaction tx = new UserTransaction();
            tx.setUserId(user.getId());
            tx.setType("BALANCE");
            tx.setAmount(delta);
            tx.setDescription("[ADMIN_ADJUST] " + reason);
            transactionRepository.save(tx);
        }

        if (req.getPoints() != null) {
            int oldPoints = user.getPoints() != null ? user.getPoints() : 0;
            int newPoints = req.getPoints();
            int delta = newPoints - oldPoints;
            user.setPoints(newPoints);

            UserTransaction tx = new UserTransaction();
            tx.setUserId(user.getId());
            tx.setType("POINTS");
            tx.setAmount(BigDecimal.valueOf(delta));
            tx.setDescription("[ADMIN_ADJUST] " + reason);
            transactionRepository.save(tx);
        }

        userRepository.save(user);
    }
}
