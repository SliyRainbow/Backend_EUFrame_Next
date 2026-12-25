package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.security.TokenBlacklistService;
import com.eypasoft.euframe.user.api.AccountStatus;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import com.eypasoft.euframe.user.api.IdentityAdministration;
import com.eypasoft.euframe.user.identity.domain.IdentityAccount;
import com.eypasoft.euframe.user.identity.application.port.out.IdentityAccountPersistencePort;
import com.eypasoft.euframe.user.growth.application.UserGrowthService;
import com.eypasoft.euframe.user.ledger.application.UserWalletService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class IdentityAdministrationServiceTest {
    @Mock private IdentityAccountPersistencePort users;
    @Mock private UserWalletService walletService;
    @Mock private UserGrowthService growthService;
    @Mock private TokenBlacklistService tokenBlacklist;
    @Mock private PasswordEncoder passwordEncoder;

    private IdentityAdministrationService service;

    @BeforeEach
    void setUp() {
        service = new IdentityAdministrationService(
                users, walletService, growthService, tokenBlacklist, passwordEncoder, 604800000L
        );
    }

    @Test
    void editorCannotPromoteUserOrResetPassword() {
        IdentityAccountView operator = operator(1L, "EDITOR");
        IdentityAccount target = user(2L, "USER");
        when(users.lockById(2L)).thenReturn(Optional.of(target));

        var roleChange = new IdentityAdministration.AccountUpdateCommand(null, null, "ADMIN", null);
        assertThatThrownBy(() -> service.updateAccount(2L, roleChange, operator))
                .isInstanceOfSatisfying(BusinessException.class,
                        exception -> assertThat(exception.getStatus()).isEqualTo(403));

        var passwordChange = new IdentityAdministration.AccountUpdateCommand(
                null, "newPassword1", "USER", null
        );
        assertThatThrownBy(() -> service.updateAccount(2L, passwordChange, operator))
                .isInstanceOfSatisfying(BusinessException.class,
                        exception -> assertThat(exception.getStatus()).isEqualTo(403));

        var usernameChange = new IdentityAdministration.AccountUpdateCommand(
                "hijacked-name", null, "USER", null
        );
        assertThatThrownBy(() -> service.updateAccount(2L, usernameChange, operator))
                .isInstanceOfSatisfying(BusinessException.class,
                        exception -> assertThat(exception.getStatus()).isEqualTo(403));

        verify(users, never()).save(target);
    }

    @Test
    void rejectsMalformedAccountStatusAndBumpsTokenVersionWhenAdministratorRenamesUsername() {
        IdentityAccountView operator = operator(1L, "ADMIN");
        IdentityAccount target = user(2L, "USER");
        target.setUsername("original");
        when(users.lockById(2L)).thenReturn(Optional.of(target));

        var invalidStatus = new IdentityAdministration.AccountUpdateCommand(null, null, "USER", "SUSPENDED");
        assertThatThrownBy(() -> service.updateAccount(2L, invalidStatus, operator))
                .isInstanceOfSatisfying(BusinessException.class,
                        exception -> assertThat(exception.getStatus()).isEqualTo(400));

        service.updateAccount(2L,
                new IdentityAdministration.AccountUpdateCommand("renamed", null, "USER", "ACTIVE"), operator);
        assertThat(target.getUsername()).isEqualTo("renamed");
        assertThat(target.getTokenVersion()).isEqualTo(1L);
        verify(users).save(target);
    }

    @Test
    void editorCanBanOrdinaryUserWhenRoleIsUnchanged() {
        IdentityAccountView operator = operator(1L, "EDITOR");
        IdentityAccount target = user(2L, "USER");
        when(users.lockById(2L)).thenReturn(Optional.of(target));

        service.updateAccount(2L,
                new IdentityAdministration.AccountUpdateCommand(null, null, "USER", "BANNED"), operator);

        assertThat(target.getStatus()).isZero();
        verify(users).save(target);
        verify(tokenBlacklist).revokeUserBefore(2L, 604800000L);
    }

    @Test
    void editorCannotModifyAnotherBackofficeAccount() {
        IdentityAccountView operator = operator(1L, "EDITOR");
        IdentityAccount target = user(2L, "ADMIN");
        when(users.lockById(2L)).thenReturn(Optional.of(target));

        var command = new IdentityAdministration.AccountUpdateCommand(null, null, "ADMIN", "BANNED");
        assertThatThrownBy(() -> service.updateAccount(2L, command, operator))
                .isInstanceOfSatisfying(BusinessException.class,
                        exception -> assertThat(exception.getStatus()).isEqualTo(403));
        verify(users, never()).save(target);
    }

    @Test
    void editorCannotBanMerchantAccountInvolvingCommerceSettlements() {
        IdentityAccountView operator = operator(1L, "EDITOR");
        IdentityAccount merchant = user(4L, "MERCHANT");
        when(users.lockById(4L)).thenReturn(Optional.of(merchant));

        var command = new IdentityAdministration.AccountUpdateCommand(null, null, "MERCHANT", "BANNED");
        assertThatThrownBy(() -> service.updateAccount(4L, command, operator))
                .isInstanceOfSatisfying(BusinessException.class,
                        exception -> assertThat(exception.getStatus()).isEqualTo(403));
        verify(users, never()).save(merchant);
    }

    @Test
    void editorCannotBanOrdinaryRoleUserWhoOwnsActiveMerchantAndAdminPasswordResetEnforcesPolicy() {
        IdentityAdministrationService guarded = new IdentityAdministrationService(
                users, walletService, growthService, tokenBlacklist, passwordEncoder, 604800000L,
                userId -> userId == 4L, com.eypasoft.euframe.common.service.RuntimeSettingsProvider.DEFAULTS
        );
        IdentityAccountView editor = operator(1L, "EDITOR");
        IdentityAccount shopOwner = user(4L, "USER");
        when(users.lockById(4L)).thenReturn(Optional.of(shopOwner));

        var banShopOwner = new IdentityAdministration.AccountUpdateCommand(null, null, "USER", "BANNED");
        assertThatThrownBy(() -> guarded.updateAccount(4L, banShopOwner, editor))
                .isInstanceOfSatisfying(BusinessException.class,
                        exception -> assertThat(exception.getStatus()).isEqualTo(403));
        verify(users, never()).save(shopOwner);

        IdentityAccountView admin = operator(9L, "ADMIN");
        var weakPassword = new IdentityAdministration.AccountUpdateCommand(null, "123456", "USER", null);
        assertThatThrownBy(() -> guarded.updateAccount(4L, weakPassword, admin))
                .isInstanceOfSatisfying(BusinessException.class,
                        exception -> assertThat(exception.getStatus()).isEqualTo(400));
        verify(users, never()).save(shopOwner);
    }

    @Test
    void administratorCanPromoteOrdinaryUser() {
        IdentityAccountView operator = operator(1L, "ADMIN");
        IdentityAccount target = user(2L, "USER");
        when(users.lockById(2L)).thenReturn(Optional.of(target));

        service.updateAccount(2L,
                new IdentityAdministration.AccountUpdateCommand(null, null, "ADMIN", null), operator);

        assertThat(target.getRole()).isEqualTo("ADMIN");
        verify(users).save(target);
    }

    /** 系统占位账号不对应真人：改密码、改状态会让它变成能登录的冒名账号，后台对它只读，钱包也不能动。 */
    @Test
    void systemAccountsAreReadOnlyEvenForAdministrators() {
        IdentityAccountView operator = operator(1L, "ADMIN");
        IdentityAccount placeholder = user(3L, "USER");
        placeholder.setStatus(AccountStatus.SYSTEM.code());
        when(users.lockById(3L)).thenReturn(Optional.of(placeholder));

        for (var command : java.util.List.of(
                new IdentityAdministration.AccountUpdateCommand(null, null, "USER", "ACTIVE"),
                new IdentityAdministration.AccountUpdateCommand(null, "newPassword1", "USER", null))) {
            assertThatThrownBy(() -> service.updateAccount(3L, command, operator))
                    .isInstanceOfSatisfying(BusinessException.class,
                            exception -> assertThat(exception.getStatus()).isEqualTo(409));
        }
        when(users.findById(3L)).thenReturn(Optional.of(placeholder));
        var adjustment = new IdentityAdministration.WalletAdjustment(java.math.BigDecimal.TEN, null, "补偿", "key-1");
        assertThatThrownBy(() -> service.adjustWallet(3L, adjustment, operator))
                .isInstanceOfSatisfying(BusinessException.class,
                        exception -> assertThat(exception.getStatus()).isEqualTo(409));
        assertThat(placeholder.getStatus()).isEqualTo(AccountStatus.SYSTEM.code());
        verify(users, never()).save(placeholder);
    }

    private IdentityAccountView operator(Long id, String role) {
        return new IdentityAccountView(id, "operator", "Operator", "", "", role, 1, 0L, 1);
    }

    private IdentityAccount user(Long id, String role) {
        IdentityAccount user = new IdentityAccount();
        user.setId(id);
        user.setRole(role);
        user.setStatus(1);
        user.setTokenVersion(0L);
        return user;
    }
}
