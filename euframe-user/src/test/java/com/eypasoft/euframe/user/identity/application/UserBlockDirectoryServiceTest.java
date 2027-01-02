package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.user.identity.application.port.out.IdentityAccountPersistencePort;
import com.eypasoft.euframe.user.identity.application.port.out.UserBlockPersistencePort;
import com.eypasoft.euframe.user.identity.domain.IdentityAccount;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class UserBlockDirectoryServiceTest {
    private static final long BLOCKER = 10L;
    private static final long BLOCKED = 20L;
    private static final long ADMIN = 30L;
    private static final long EDITOR = 31L;

    private final UserBlockPersistencePort blocks = mock(UserBlockPersistencePort.class);
    private final IdentityAccountPersistencePort accounts = mock(IdentityAccountPersistencePort.class);
    private final UserBlockDirectoryService service = new UserBlockDirectoryService(blocks, accounts);

    @Test
    void isBlockedEnforcesBlockForRegularUsersAndExemptsStaff() {
        when(blocks.exists(BLOCKER, BLOCKED)).thenReturn(true);
        when(accounts.findById(BLOCKED)).thenReturn(Optional.of(account(BLOCKED, "USER")));
        assertThat(service.isBlocked(BLOCKER, BLOCKED)).isTrue();

        when(blocks.exists(BLOCKER, ADMIN)).thenReturn(true);
        when(accounts.findById(ADMIN)).thenReturn(Optional.of(account(ADMIN, "ADMIN")));
        assertThat(service.isBlocked(BLOCKER, ADMIN)).isFalse();

        when(blocks.exists(BLOCKER, EDITOR)).thenReturn(true);
        when(accounts.findById(EDITOR)).thenReturn(Optional.of(account(EDITOR, "EDITOR")));
        assertThat(service.isBlocked(BLOCKER, EDITOR)).isFalse();
    }

    @Test
    void isBlockedBetweenChecksBothDirectionsAndExemptsStaffActor() {
        when(blocks.existsBetween(BLOCKER, BLOCKED)).thenReturn(true);
        when(accounts.findById(BLOCKER)).thenReturn(Optional.of(account(BLOCKER, "USER")));
        assertThat(service.isBlockedBetween(BLOCKER, BLOCKED)).isTrue();

        when(blocks.existsBetween(ADMIN, BLOCKED)).thenReturn(true);
        when(accounts.findById(ADMIN)).thenReturn(Optional.of(account(ADMIN, "ADMIN")));
        assertThat(service.isBlockedBetween(ADMIN, BLOCKED)).isFalse();

        when(blocks.existsBetween(EDITOR, BLOCKED)).thenReturn(true);
        when(accounts.findById(EDITOR)).thenReturn(Optional.of(account(EDITOR, "EDITOR")));
        assertThat(service.isBlockedBetween(EDITOR, BLOCKED)).isFalse();
    }

    @Test
    void blockedUserIdsForViewerReturnsBlockedIdsForRegularUserAndEmptyForAnonymousOrStaff() {
        assertThat(service.blockedUserIdsForViewer(null)).isEmpty();
        assertThat(service.blockedUserIdsForViewer(0L)).isEmpty();
        verifyNoInteractions(blocks, accounts);

        when(blocks.findBlockedUserIds(BLOCKER, UserBlockDirectoryService.MAX_LIMIT)).thenReturn(List.of(BLOCKED, 21L));
        when(accounts.findById(BLOCKER)).thenReturn(Optional.of(account(BLOCKER, "USER")));
        assertThat(service.blockedUserIdsForViewer(BLOCKER)).containsExactlyInAnyOrder(BLOCKED, 21L);

        when(blocks.findBlockedUserIds(ADMIN, UserBlockDirectoryService.MAX_LIMIT)).thenReturn(List.of(BLOCKED));
        when(accounts.findById(ADMIN)).thenReturn(Optional.of(account(ADMIN, "ADMIN")));
        assertThat(service.blockedUserIdsForViewer(ADMIN)).isEmpty();

        when(blocks.findBlockedUserIds(EDITOR, UserBlockDirectoryService.MAX_LIMIT)).thenReturn(List.of(BLOCKED));
        when(accounts.findById(EDITOR)).thenReturn(Optional.of(account(EDITOR, "EDITOR")));
        assertThat(service.blockedUserIdsForViewer(EDITOR)).isEmpty();
    }

    @Test
    void blockerIdsOfBatchesQueryAndChecksStaffOncePerActor() {
        assertThat(service.blockerIdsOf(List.of(), BLOCKED)).isEmpty();
        assertThat(service.blockerIdsOf(List.of(BLOCKED, 0L, -1L), BLOCKED)).isEmpty();
        verifyNoInteractions(blocks, accounts);

        when(blocks.findBlockerIdsForBlocked(Set.of(BLOCKER, 11L, 12L), BLOCKED)).thenReturn(Set.of(BLOCKER, 12L));
        when(accounts.findById(BLOCKED)).thenReturn(Optional.of(account(BLOCKED, "USER")));
        assertThat(service.blockerIdsOf(List.of(BLOCKER, 11L, 12L, BLOCKED), BLOCKED))
                .containsExactlyInAnyOrder(BLOCKER, 12L);
        verify(blocks, times(1)).findBlockerIdsForBlocked(Set.of(BLOCKER, 11L, 12L), BLOCKED);
        verify(accounts, times(1)).findById(BLOCKED);

        when(blocks.findBlockerIdsForBlocked(Set.of(BLOCKER, 11L), ADMIN)).thenReturn(Set.of(BLOCKER));
        when(accounts.findById(ADMIN)).thenReturn(Optional.of(account(ADMIN, "ADMIN")));
        assertThat(service.blockerIdsOf(List.of(BLOCKER, 11L), ADMIN)).isEmpty();
        verify(accounts, times(1)).findById(ADMIN);
    }

    private static IdentityAccount account(long id, String role) {
        IdentityAccount account = new IdentityAccount();
        account.setId(id);
        account.setRole(role);
        account.setStatus(1);
        return account;
    }
}
