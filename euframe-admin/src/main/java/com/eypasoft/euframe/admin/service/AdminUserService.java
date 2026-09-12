package com.eypasoft.euframe.admin.service;

import com.eypasoft.euframe.admin.dto.AdminDTO;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.user.api.ContentAccessPassAdministration;
import com.eypasoft.euframe.user.api.IdentityAdministration;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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
        return identity.searchAccounts(keyword, page, size).map(AdminDTO.AdminUserView::from);
    }

    @Transactional(readOnly = true)
    public AdminDTO.AdminUserView getUserDetail(Long id) {
        return AdminDTO.AdminUserView.from(identity.getAccount(id));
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
}
