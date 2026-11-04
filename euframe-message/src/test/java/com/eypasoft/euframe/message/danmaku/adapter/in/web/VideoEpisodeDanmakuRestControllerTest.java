package com.eypasoft.euframe.message.danmaku.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.message.danmaku.adapter.in.web.dto.VideoEpisodeDanmakuPage;
import com.eypasoft.euframe.message.danmaku.application.VideoEpisodeAccessGuard;
import com.eypasoft.euframe.message.danmaku.application.VideoEpisodeDanmakuService;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class VideoEpisodeDanmakuRestControllerTest {

    @Test
    void passesTheAuthenticatedViewerIdToTheAccessGuard() {
        VideoEpisodeDanmakuService danmaku = mock(VideoEpisodeDanmakuService.class);
        VideoEpisodeAccessGuard access = mock(VideoEpisodeAccessGuard.class);
        AuthenticatedUser viewer = mock(AuthenticatedUser.class);
        when(viewer.getId()).thenReturn(42L);
        // A logged-in pass-holder must be resolved by id; the previous null hardcode denied them.
        when(access.canAccess(42L, 11L)).thenReturn(true);
        VideoEpisodeDanmakuPage history = new VideoEpisodeDanmakuPage(List.of(), null, false);
        when(danmaku.historyPage(11L, "", 200)).thenReturn(history);

        var result = new VideoEpisodeDanmakuRestController(danmaku, access).history(11L, viewer, "", 200, null, null);

        assertSame(history, result.getData());
        verify(access).canAccess(42L, 11L);
        verify(danmaku).historyPage(11L, "", 200);
    }

    @Test
    void treatsAnonymousRequestsAsGuests() {
        VideoEpisodeDanmakuService danmaku = mock(VideoEpisodeDanmakuService.class);
        VideoEpisodeAccessGuard access = mock(VideoEpisodeAccessGuard.class);
        when(access.canAccess(null, 11L)).thenReturn(true);
        when(danmaku.historyPage(11L, "", 200))
                .thenReturn(new VideoEpisodeDanmakuPage(List.of(), null, false));

        new VideoEpisodeDanmakuRestController(danmaku, access).history(11L, null, "", 200, null, null);

        verify(access).canAccess(null, 11L);
    }

    @Test
    void hidesEpisodesTheViewerCannotAccess() {
        VideoEpisodeDanmakuService danmaku = mock(VideoEpisodeDanmakuService.class);
        VideoEpisodeAccessGuard access = mock(VideoEpisodeAccessGuard.class);
        AuthenticatedUser viewer = mock(AuthenticatedUser.class);
        when(viewer.getId()).thenReturn(42L);
        when(access.canAccess(42L, 11L)).thenReturn(false);

        BusinessException error = assertThrows(BusinessException.class,
                () -> new VideoEpisodeDanmakuRestController(danmaku, access).history(11L, viewer, "", 200, null, null));

        assertEquals(404, error.getCode());
        verifyNoInteractions(danmaku);
    }
}
