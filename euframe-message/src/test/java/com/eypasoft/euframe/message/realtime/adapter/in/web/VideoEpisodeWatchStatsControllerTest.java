package com.eypasoft.euframe.message.realtime.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.message.danmaku.application.VideoEpisodeAccessGuard;
import com.eypasoft.euframe.message.realtime.application.SocketStatsService;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class VideoEpisodeWatchStatsControllerTest {

    @Test
    void passesTheAuthenticatedViewerIdToTheAccessGuard() {
        SocketStatsService stats = mock(SocketStatsService.class);
        VideoEpisodeAccessGuard access = mock(VideoEpisodeAccessGuard.class);
        AuthenticatedUser viewer = mock(AuthenticatedUser.class);
        when(viewer.getId()).thenReturn(42L);
        // The guard must be consulted with the real viewer id so a pass-holder's rating is applied.
        when(access.canAccess(42L, 11L)).thenReturn(true);
        when(stats.getOnlineCount("episode:11")).thenReturn(3);

        var result = new VideoEpisodeWatchStatsController(stats, access).watching(11L, viewer);

        assertEquals(3, result.getData().watching());
        verify(access).canAccess(42L, 11L);
        verify(stats).getOnlineCount("episode:11");
    }

    @Test
    void treatsAnonymousRequestsAsGuests() {
        SocketStatsService stats = mock(SocketStatsService.class);
        VideoEpisodeAccessGuard access = mock(VideoEpisodeAccessGuard.class);
        when(access.canAccess(null, 11L)).thenReturn(true);
        when(stats.getOnlineCount("episode:11")).thenReturn(1);

        var result = new VideoEpisodeWatchStatsController(stats, access).watching(11L, null);

        assertEquals(1, result.getData().watching());
        verify(access).canAccess(null, 11L);
    }

    @Test
    void hidesEpisodesTheViewerCannotAccess() {
        SocketStatsService stats = mock(SocketStatsService.class);
        VideoEpisodeAccessGuard access = mock(VideoEpisodeAccessGuard.class);
        AuthenticatedUser viewer = mock(AuthenticatedUser.class);
        when(viewer.getId()).thenReturn(42L);
        when(access.canAccess(42L, 11L)).thenReturn(false);

        BusinessException error = assertThrows(BusinessException.class,
                () -> new VideoEpisodeWatchStatsController(stats, access).watching(11L, viewer));

        assertEquals(404, error.getCode());
        verifyNoInteractions(stats);
    }
}
