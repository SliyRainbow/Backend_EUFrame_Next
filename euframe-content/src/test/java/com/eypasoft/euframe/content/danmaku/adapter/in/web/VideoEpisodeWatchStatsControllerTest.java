package com.eypasoft.euframe.content.danmaku.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.content.api.danmaku.VideoEpisodeAccessGuard;
import com.eypasoft.euframe.content.api.danmaku.VideoEpisodePresencePort;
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
        VideoEpisodePresencePort presence = mock(VideoEpisodePresencePort.class);
        VideoEpisodeAccessGuard access = mock(VideoEpisodeAccessGuard.class);
        AuthenticatedUser viewer = mock(AuthenticatedUser.class);
        when(viewer.getId()).thenReturn(42L);
        when(access.canAccess(42L, 11L)).thenReturn(true);
        when(presence.countWatching(11L)).thenReturn(3);

        var result = new VideoEpisodeWatchStatsController(presence, access).watching(11L, viewer);

        assertEquals(3, result.data().watching());
        verify(access).canAccess(42L, 11L);
        verify(presence).countWatching(11L);
    }

    @Test
    void treatsAnonymousRequestsAsGuests() {
        VideoEpisodePresencePort presence = mock(VideoEpisodePresencePort.class);
        VideoEpisodeAccessGuard access = mock(VideoEpisodeAccessGuard.class);
        when(access.canAccess(null, 11L)).thenReturn(true);
        when(presence.countWatching(11L)).thenReturn(1);

        var result = new VideoEpisodeWatchStatsController(presence, access).watching(11L, null);

        assertEquals(1, result.data().watching());
        verify(access).canAccess(null, 11L);
    }

    @Test
    void hidesEpisodesTheViewerCannotAccess() {
        VideoEpisodePresencePort presence = mock(VideoEpisodePresencePort.class);
        VideoEpisodeAccessGuard access = mock(VideoEpisodeAccessGuard.class);
        AuthenticatedUser viewer = mock(AuthenticatedUser.class);
        when(viewer.getId()).thenReturn(42L);
        when(access.canAccess(42L, 11L)).thenReturn(false);

        BusinessException error = assertThrows(BusinessException.class,
                () -> new VideoEpisodeWatchStatsController(presence, access).watching(11L, viewer));

        assertEquals(404, error.getStatus());
        verifyNoInteractions(presence);
    }
}
