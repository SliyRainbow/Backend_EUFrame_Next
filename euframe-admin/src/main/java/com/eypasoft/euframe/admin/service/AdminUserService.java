package com.eypasoft.euframe.admin.service;

import com.eypasoft.euframe.admin.dto.AdminDTO;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.user.api.ContentAccessPassAdministration;
import com.eypasoft.euframe.user.api.IdentityAdministration;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

/**
 * 管理后台用户档案、内容通行证与资产调整编排服务。
 *
 * <p>角色最小权限：非 {@code ADMIN} 角色（如 {@code EDITOR}）查看用户列表与详情时自动对电子邮箱、手机号脱敏并隐藏人民币现金余额。</p>
 */
@Service
public class AdminUserService {
    private final IdentityAdministration identity;
    private final ContentAccessPassAdministration accessPasses;

    public AdminUserService(IdentityAdministration identity, ContentAccessPassAdministration accessPasses) {
        this.identity = identity;
        this.accessPasses = accessPasses;
    }

    @Transactional(readOnly = true)
    public ContentAccessPassAdministration.PassView getContentAccessPass(Long userId) {
        return accessPasses.findCurrent(userId).orElse(null);
    }

    public ContentAccessPassAdministration.PassView grantContentAccessPass(
            Long userId, ContentAccessPassAdministration.GrantCommand command, AuthenticatedAccount operator) {
        return accessPasses.grant(userId, command, operator);
    }

    public void revokeContentAccessPass(Long userId, AuthenticatedAccount operator) {
        accessPasses.revoke(userId, operator);
    }

    @Transactional(readOnly = true)
    public PageResult<AdminDTO.AdminUserView> getUserList(String keyword, int page, int size) {
        return getUserList(keyword, page, size, null);
    }

    @Transactional(readOnly = true)
    public PageResult<AdminDTO.AdminUserView> getUserList(
            String keyword, int page, int size, AuthenticatedAccount operator) {
        boolean maskSensitive = shouldMaskForOperator(operator);
        return identity.searchAccounts(keyword, page, size)
                .map(account -> toView(account, maskSensitive));
    }

    @Transactional(readOnly = true)
    public AdminDTO.AdminUserView getUserDetail(Long id) {
        return getUserDetail(id, null);
    }

    @Transactional(readOnly = true)
    public AdminDTO.AdminUserView getUserDetail(Long id, AuthenticatedAccount operator) {
        return toView(identity.getAccount(id), shouldMaskForOperator(operator));
    }

    public void updateUser(Long id, AdminDTO.UserUpdateReq request, AuthenticatedAccount operator) {
        identity.updateAccount(id, new IdentityAdministration.AccountUpdateCommand(
                request.getUsername(), request.getPassword(), request.getRole(), request.getStatus()
        ), operator);
    }

    public void updateWallet(Long id, AdminDTO.WalletUpdateReq request, AuthenticatedAccount operator) {
        identity.adjustWallet(id, new IdentityAdministration.WalletAdjustment(
                request.getBalance(), request.getPoints(), request.getReason(), request.getIdempotencyKey()
        ), operator);
    }

    private static boolean shouldMaskForOperator(AuthenticatedAccount operator) {
        return operator == null || !"ADMIN".equalsIgnoreCase(operator.getRole());
    }

    private static AdminDTO.AdminUserView toView(
            IdentityAdministration.AdminAccountView account, boolean maskSensitive) {
        AdminDTO.AdminUserView view = AdminDTO.AdminUserView.from(account);
        if (maskSensitive) {
            view.setEmail(maskEmail(view.getEmail()));
            view.setPhone(maskPhone(view.getPhone()));
            view.setBalance(BigDecimal.ZERO);
        }
        return view;
    }

    private static String maskEmail(String email) {
        if (email == null || email.isBlank()) return email;
        int at = email.indexOf('@');
        if (at <= 0) return "***";
        String prefix = email.substring(0, 1);
        return prefix + "***" + email.substring(at);
    }

    private static String maskPhone(String phone) {
        if (phone == null || phone.isBlank()) return phone;
        String trimmed = phone.trim();
        if (trimmed.length() < 7) return "***";
        return trimmed.substring(0, 3) + "****" + trimmed.substring(trimmed.length() - 4);
    }
}
