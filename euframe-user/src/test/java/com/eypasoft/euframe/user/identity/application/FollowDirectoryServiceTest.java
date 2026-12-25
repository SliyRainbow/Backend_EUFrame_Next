package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.user.identity.application.port.out.FollowPersistencePort;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class FollowDirectoryServiceTest {

    @Test
    void nonPositiveLimitsShortCircuitAndOversizedOnesAreCapped() {
        var follows = mock(FollowPersistencePort.class);
        when(follows.findFollowedActiveAccountIds(1L, FollowDirectoryService.MAX_LIMIT)).thenReturn(List.of(2L));
        var service = new FollowDirectoryService(follows);

        assertThat(service.followedAccountIds(1L, 0)).isEmpty();
        assertThat(service.followedAccountIds(1L, 100_000)).containsExactly(2L);
        verify(follows).findFollowedActiveAccountIds(1L, FollowDirectoryService.MAX_LIMIT);
        verifyNoMoreInteractions(follows);
    }
}
