package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.common.utils.AvatarUrlNormalizer;
import com.eypasoft.euframe.common.utils.TokenBlacklistService;
import com.eypasoft.euframe.user.api.AccountStatus;
import com.eypasoft.euframe.user.api.IdentityAdministration;
import com.eypasoft.euframe.user.ledger.domain.WalletBalance;
import com.eypasoft.euframe.user.growth.application.UserGrowthService;
import com.eypasoft.euframe.user.identity.adapter.out.persistence.User;
import com.eypasoft.euframe.user.identity.adapter.out.persistence.UserRepository;
import com.eypasoft.euframe.user.ledger.application.UserWalletService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

@Service
public class IdentityAdministrationService implements IdentityAdministration {
    private final UserRepository users;
    private final UserWalletService walletService;
    private final UserGrowthService growthService;
    private final TokenBlacklistService tokenBlacklist;
    private final PasswordEncoder passwordEncoder;
    private final long jwtMaxLifeMs;

    public IdentityAdministrationService(
            UserRepository users,
            UserWalletService walletService,
            UserGrowthService growthService,
            TokenBlacklistService tokenBlacklist,
            PasswordEncoder passwordEncoder,
            @Value("${jwt.expiration}") long jwtMaxLifeMs
    ) {
        this.users = users;
        this.walletService = walletService;
        this.growthService = growthService;
        this.tokenBlacklist = tokenBlacklist;
        this.passwordEncoder = passwordEncoder;
        this.jwtMaxLifeMs = jwtMaxLifeMs;
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<AdminAccountView> searchAccounts(String keyword, int page, int size) {
        int safePage = Math.max(1, page);
        int safeSize = Math.min(Math.max(1, size), 100);
        String normalizedKeyword = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        Page<User> result = users.searchAdminUsers(normalizedKeyword,
                PageRequest.of(safePage - 1, safeSize, Sort.by("id").descending()));
        List<Long> ids = result.getContent().stream().map(User::getId).toList();
        Map<Long, WalletBalance> walletByUser = walletService.getWalletSnapshots(ids);
        Map<Long, UserGrowthService.GrowthAccountSnapshot> growthByUser = growthService.getAccountSnapshots(ids);
        Page<AdminAccountView> mapped = result.map(user -> view(
                user,
                walletByUser.getOrDefault(user.getId(), WalletBalance.opening()),
                growthByUser.getOrDefault(user.getId(), UserGrowthService.GrowthAccountSnapshot.empty())
        ));
        return pageResult(mapped);
    }

    @Override
    @Transactional(readOnly = true)
    public AdminAccountView getAccount(Long userId) {
        User user = requireUser(userId);
        return view(user, walletService.getWalletSnapshot(userId), growthService.getAccountSnapshot(userId));
    }

    @Override
    @Transactional
    public void updateAccount(Long userId, AccountUpdateCommand command, AuthenticatedAccount operator) {
        requireBackoffice(operator);
        User user = requireUser(userId);
        enforceUpdateBoundary(operator, user, command);

        if (command.username() != null && !command.username().isBlank()) {
            String username = command.username().trim();
            if (!username.equalsIgnoreCase(user.getUsername()) && users.existsByUsername(username)) {
                throw new BusinessException(409, "用户名已被占用");
            }
            user.setUsername(username);
        }

        boolean authenticationChanged = false;
        if (command.role() != null && !command.role().isBlank()
                && !Objects.equals(user.getRole(), command.role())) {
            user.setRole(command.role());
            authenticationChanged = true;
        }
        if (command.status() != null) {
            AccountStatus targetStatus = "ACTIVE".equalsIgnoreCase(command.status()) ? AccountStatus.ACTIVE : AccountStatus.BANNED;
            if (!Integer.valueOf(targetStatus.code()).equals(user.getStatus())) {
                user.setStatus(targetStatus.code());
                authenticationChanged = true;
            }
        }
        boolean passwordChanged = command.password() != null && !command.password().isBlank();
        if (passwordChanged) {
            user.setPassword(passwordEncoder.encode(command.password()));
            authenticationChanged = true;
        }
        if (authenticationChanged) user.bumpTokenVersion();

        try {
            users.saveAndFlush(user);
        } catch (DataIntegrityViolationException exception) {
            throw new BusinessException(409, "用户名或邮箱已被占用");
        }

        boolean banned = command.status() != null && "BANNED".equalsIgnoreCase(command.status());
        if (passwordChanged || banned) tokenBlacklist.revokeUserBefore(user.getId(), jwtMaxLifeMs);
    }

    @Override
    @Transactional
    public void adjustWallet(Long userId, WalletAdjustment command, AuthenticatedAccount operator) {
        requireAdministrator(operator);
        requireNotSystem(requireUser(userId));
        if (command.balance() == null && command.points() == null) {
            throw new BusinessException("余额和积分至少填写一项");
        }
        walletService.adjustTo(userId, command.balance(), command.points(),
                "ADMIN_WALLET:" + command.idempotencyKey(), operator.getId(), command.reason().trim());
    }

    private User requireUser(Long id) {
        return users.findById(id).orElseThrow(() -> new BusinessException("用户不存在"));
    }

    /**
     * 系统占位账号（比如承接老站游客评论的「历史访客」）不对应真人：给它改密码、改状态就成了一个能登录的冒名账号，
     * 给它加钱更没有对象。后台对它只读。
     */
    private static void requireNotSystem(User user) {
        if (AccountStatus.of(user.getStatus()) == AccountStatus.SYSTEM) {
            throw new BusinessException(409, "系统账号不能修改");
        }
    }

    private void requireBackoffice(AuthenticatedAccount operator) {
        if (operator == null || !isBackoffice(operator.getRole())) {
            throw new BusinessException(403, "无权执行用户管理操作");
        }
    }

    private void requireAdministrator(AuthenticatedAccount operator) {
        if (operator == null || !isAdministrator(operator.getRole())) {
            throw new BusinessException(403, "仅管理员可以执行资金调整操作");
        }
    }

    private void enforceUpdateBoundary(
            AuthenticatedAccount operator, User target, AccountUpdateCommand command) {
        requireNotSystem(target);
        boolean administrator = isAdministrator(operator.getRole());
        boolean targetIsBackoffice = isBackoffice(target.getRole());
        if (!administrator) {
            if (targetIsBackoffice) {
                throw new BusinessException(403, "审核员不能修改后台工作人员账号");
            }
            if (command.password() != null && !command.password().isBlank()) {
                throw new BusinessException(403, "仅管理员可以重置用户密码");
            }
            if (command.role() != null && !command.role().isBlank()
                    && !Objects.equals(command.role(), target.getRole())) {
                throw new BusinessException(403, "仅管理员可以变更用户角色");
            }
            return;
        }
        if (Objects.equals(operator.getId(), target.getId())) {
            if (command.role() != null && !command.role().isBlank()
                    && !Objects.equals(command.role(), target.getRole())) {
                throw new BusinessException(403, "管理员不能修改自己的角色");
            }
            if ("BANNED".equalsIgnoreCase(command.status())) {
                throw new BusinessException(403, "管理员不能封禁自己的账号");
            }
        }
    }

    private boolean isBackoffice(String role) {
        return "ADMIN".equals(role) || "EDITOR".equals(role);
    }

    private boolean isAdministrator(String role) {
        return "ADMIN".equals(role);
    }

    private static <T> PageResult<T> pageResult(Page<T> page) {
        return new PageResult<>(page.getContent(), page.getTotalElements(), page.getTotalPages(),
                page.getNumber(), page.getSize(), page.isFirst(), page.isLast(), page.isEmpty(),
                page.getNumberOfElements());
    }

    private AdminAccountView view(
            User user, WalletBalance wallet,
            UserGrowthService.GrowthAccountSnapshot growth) {
        return new AdminAccountView(
                user.getId(), user.getUsername(), user.getEmail(), user.getPhone(), user.getNickname(),
                AvatarUrlNormalizer.normalizeForResponse(user.getAvatar()), user.getRole(), user.getStatus(),
                wallet.balance(), wallet.points(), growth.level(), growth.experience(),
                user.getCreatedAt(), user.getUpdatedAt()
        );
    }
}
