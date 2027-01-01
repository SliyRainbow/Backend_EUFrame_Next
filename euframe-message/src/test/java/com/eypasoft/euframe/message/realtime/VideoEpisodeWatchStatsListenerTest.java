package com.eypasoft.euframe.message.realtime;

import com.eypasoft.euframe.message.realtime.application.SocketStatsService;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import java.util.Map;
import java.util.Set;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoMoreInteractions;

class VideoEpisodeWatchStatsListenerTest {
    @Test
    void unchangedLeasesAreNotBroadcastAndExpiredViewersAreCorrected() {
        var stats = mock(SocketStatsService.class);
        var messaging = mock(SimpMessagingTemplate.class);
        var listener = new VideoEpisodeWatchStatsListener(stats, messaging);
        when(stats.renewLeases()).thenReturn(Set.of("episode:42"));
        when(stats.getOnlineCount("episode:42")).thenReturn(2, 2, 1);
        listener.refreshPresence();
        listener.refreshPresence();
        listener.refreshPresence();
        verify(messaging).convertAndSend("/topic/video-episode.stats.42", (Object) Map.of("watching", 2));
        verify(messaging).convertAndSend("/topic/video-episode.stats.42", (Object) Map.of("watching", 1));
        verifyNoMoreInteractions(messaging);
    }
}
