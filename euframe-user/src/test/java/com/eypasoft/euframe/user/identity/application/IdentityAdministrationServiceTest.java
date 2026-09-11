package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.utils.TokenBlacklistService;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import com.eypasoft.euframe.user.api.IdentityAdministration;
import com.eypasoft.euframe.user.identity.adapter.out.persistence.User;
import com.eypasoft.euframe.user.growth.adapter.out.persistence.UserGrowthAccountRepository;
import com.eypasoft.euframe.user.identity.adapter.out.persistence.UserRepository;
import com.eypasoft.euframe.user.growth.application.UserGrowthService;
import com.eypasoft.euframe.user.identity.application.IdentityAdministrationService;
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
    @Mock private UserRepository users;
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
        User target = user(2L, "USER");
        when(users.findById(2L)).thenReturn(Optional.of(target));

        var roleChange = new IdentityAdministration.AccountUpdateCommand(null, null, "ADMIN", null);
        assertThatThrownBy(() -> service.updateAccount(2L, roleChange, operator))
                .isInstanceOfSatisfying(BusinessException.class,
                        exception -> assertThat(exception.getCode()).isEqualTo(403));

        var passwordChange = new IdentityAdministration.AccountUpdateCommand(
                null, "newPassword1", "USER", null
        );
        assertThatThrownBy(() -> service.updateAccount(2L, passwordChange, operator))
                .isInstanceOfSatisfying(BusinessException.class,
                        exception -> assertThat(exception.getCode()).isEqualTo(403));

        verify(users, never()).saveAndFlush(target);
    }

    @Test
    void editorCanBanOrdinaryUserWhenRoleIsUnchanged() {
        IdentityAccountView operator = operator(1L, "EDITOR");
        User target = user(2L, "USER");
        when(users.findById(2L)).thenReturn(Optional.of(target));

        service.updateAccount(2L,
                new IdentityAdministration.AccountUpdateCommand(null, null, "USER", "BANNED"), operator);

        assertThat(target.getStatus()).isZero();
        verify(users).saveAndFlush(target);
        verify(tokenBlacklist).revokeUserBefore(2L, 604800000L);
    }

    @Test
    void editorCannotModifyAnotherBackofficeAccount() {
        IdentityAccountView operator = operator(1L, "EDITOR");
        User target = user(2L, "ADMIN");
        when(users.findById(2L)).thenReturn(Optional.of(target));

        var command = new IdentityAdministration.AccountUpdateCommand(null, null, "ADMIN", "BANNED");
        assertThatThrownBy(() -> service.updateAccount(2L, command, operator))
                .isInstanceOfSatisfying(BusinessException.class,
                        exception -> assertThat(exception.getCode()).isEqualTo(403));
        verify(users, never()).saveAndFlush(target);
    }

    @Test
    void administratorCanPromoteOrdinaryUser() {
        IdentityAccountView operator = operator(1L, "ADMIN");
        User target = user(2L, "USER");
        when(users.findById(2L)).thenReturn(Optional.of(target));

        service.updateAccount(2L,
                new IdentityAdministration.AccountUpdateCommand(null, null, "ADMIN", null), operator);

        assertThat(target.getRole()).isEqualTo("ADMIN");
        verify(users).saveAndFlush(target);
    }

    private IdentityAccountView operator(Long id, String role) {
        return new IdentityAccountView(id, "operator", "Operator", "", "", role, 1, 0L, 1);
    }

    private User user(Long id, String role) {
        User user = new User();
        user.setId(id);
        user.setRole(role);
        user.setStatus(1);
        user.setTokenVersion(0L);
        return user;
    }
}
