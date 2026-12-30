package com.eypasoft.euframe.user.identity.application.privacy;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.user.identity.application.port.out.FollowChangePort;
import com.eypasoft.euframe.user.identity.application.port.out.FollowPersistencePort;
import com.eypasoft.euframe.user.identity.application.port.out.IdentityAccountPersistencePort;
import com.eypasoft.euframe.user.identity.application.port.out.UserBlockPersistencePort;
import com.eypasoft.euframe.user.identity.domain.IdentityAccount;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UserBlockServiceTest {
    private static final long BLOCKER = 10L;
    private static final long TARGET = 20L;

    private final UserBlockPersistencePort blocks = mock(UserBlockPersistencePort.class);
    private final IdentityAccountPersistencePort accounts = mock(IdentityAccountPersistencePort.class);
    private final FollowPersistencePort follows = mock(FollowPersistencePort.class);
    private final FollowChangePort followChanges = mock(FollowChangePort.class);
    private final UserBlockService service = new UserBlockService(blocks, accounts, follows, followChanges);

    @Test
    void blockInsertsBlockAndDeletesBothFollowDirectionsAndNotifiesFollowChangePort() {
        when(accounts.findById(TARGET)).thenReturn(Optional.of(account(TARGET, "USER")));
        when(follows.unfollow(BLOCKER, TARGET)).thenReturn(true);
        when(follows.unfollow(TARGET, BLOCKER)).thenReturn(true);

        service.block(BLOCKER, TARGET);

        verify(blocks).insert(BLOCKER, TARGET);
        verify(follows).unfollow(BLOCKER, TARGET);
        verify(follows).unfollow(TARGET, BLOCKER);
        verify(followChanges).followingChanged(BLOCKER);
        verify(followChanges).followingChanged(TARGET);
    }

    @Test
    void blockOnlyNotifiesFollowChangePortForDirectionsThatActuallyExisted() {
        when(accounts.findById(TARGET)).thenReturn(Optional.of(account(TARGET, "USER")));
        when(follows.unfollow(BLOCKER, TARGET)).thenReturn(true);
        when(follows.unfollow(TARGET, BLOCKER)).thenReturn(false);

        service.block(BLOCKER, TARGET);

        verify(blocks).insert(BLOCKER, TARGET);
        verify(followChanges).followingChanged(BLOCKER);
        verify(followChanges, never()).followingChanged(TARGET);
    }

    @Test
    void blockRejectsBlockingStaffAccounts() {
        when(accounts.findById(TARGET)).thenReturn(Optional.of(account(TARGET, "ADMIN")));

        assertThatThrownBy(() -> service.block(BLOCKER, TARGET))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(400);
                    assertThat(ex.getMessageKey()).isEqualTo("user.cannot_block_staff");
                });
        verify(blocks, never()).insert(BLOCKER, TARGET);
        verify(follows, never()).unfollow(BLOCKER, TARGET);
    }

    @Test
    void blockRejectsBlockingSelf() {
        assertThatThrownBy(() -> service.block(BLOCKER, BLOCKER))
                .isInstanceOfSatisfying(BusinessException.class, ex -> assertThat(ex.getStatus()).isEqualTo(400));
        verify(blocks, never()).insert(BLOCKER, BLOCKER);
    }

    private static IdentityAccount account(long id, String role) {
        IdentityAccount account = new IdentityAccount();
        account.setId(id);
        account.setRole(role);
        account.setStatus(1);
        return account;
    }
}
