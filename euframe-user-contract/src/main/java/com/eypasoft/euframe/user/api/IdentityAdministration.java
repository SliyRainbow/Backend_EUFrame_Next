package com.eypasoft.euframe.user.api;

import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.common.model.PageResult;

import java.math.BigDecimal;
import java.time.Instant;

/** Administrative identity boundary. Authorization rules are enforced by the identity module. */
public interface IdentityAdministration {
    PageResult<AdminAccountView> searchAccounts(String keyword, int page, int size);
    AdminAccountView getAccount(Long userId);
    void updateAccount(Long userId, AccountUpdateCommand command, AuthenticatedAccount operator);
    void adjustWallet(Long userId, WalletAdjustment command, AuthenticatedAccount operator);

    record AccountUpdateCommand(String username, String password, String role, String status) { }
    record WalletAdjustment(BigDecimal balance, Long points, String reason, String idempotencyKey) { }
    record AdminAccountView(
            Long id, String username, String email, String phone, String nickname, String avatar,
            String role, Integer status, BigDecimal balance, Long points, Integer level,
            Long experience, Instant createdAt, Instant updatedAt
    ) { }
}
