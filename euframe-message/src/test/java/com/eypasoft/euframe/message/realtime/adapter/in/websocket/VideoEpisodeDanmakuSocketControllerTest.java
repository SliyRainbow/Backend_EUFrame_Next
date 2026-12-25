package com.eypasoft.euframe.message.realtime.adapter.in.websocket;

import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.content.api.danmaku.VideoEpisodeAccessGuard;
import com.eypasoft.euframe.content.api.danmaku.VideoEpisodeDanmakuUseCase;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class VideoEpisodeDanmakuSocketControllerTest {

    @Test
    void delegatesPersistenceAndOutboxCreationToService() {
        VideoEpisodeDanmakuUseCase service = mock(VideoEpisodeDanmakuUseCase.class);
        VideoEpisodeAccessGuard access = mock(VideoEpisodeAccessGuard.class);
        RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
        VideoEpisodeDanmakuSocketController controller = new VideoEpisodeDanmakuSocketController(
                service, access, settings
        );
        VideoEpisodeDanmakuPayload payload = payload();
        when(settings.allowDanmaku()).thenReturn(true);
        when(access.canAccess(9L, 11L)).thenReturn(true);

        controller.send(11L, payload, () -> "9");

        verify(service).save(11L, 9L, payload.toCommand());
    }

    @Test
    void inaccessibleEpisodeIsNotPersistedOrBroadcast() {
        VideoEpisodeDanmakuUseCase service = mock(VideoEpisodeDanmakuUseCase.class);
        VideoEpisodeAccessGuard access = mock(VideoEpisodeAccessGuard.class);
        RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
        when(settings.allowDanmaku()).thenReturn(true);
        when(access.canAccess(9L, 11L)).thenReturn(false);

        new VideoEpisodeDanmakuSocketController(service, access, settings)
                .send(11L, payload(), () -> "9");

        verifyNoInteractions(service);
    }

    private VideoEpisodeDanmakuPayload payload() {
        VideoEpisodeDanmakuPayload payload = new VideoEpisodeDanmakuPayload();
        payload.setText("hello");
        payload.setTime(1.0);
        payload.setColor("#FFFFFF");
        payload.setMode(0);
        return payload;
    }
}
