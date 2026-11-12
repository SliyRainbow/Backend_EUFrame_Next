package com.eypasoft.euframe.message.danmaku.adapter.out.realtime;

import com.eypasoft.euframe.message.danmaku.application.port.out.VideoEpisodeDanmakuEventPort;
import com.eypasoft.euframe.message.danmaku.application.query.VideoEpisodeDanmakuView;
import com.eypasoft.euframe.message.realtime.RealtimeEventConsumer;
import com.eypasoft.euframe.message.realtime.RealtimeEventPayloads;
import com.eypasoft.euframe.message.realtime.RealtimeOutboxService;
import org.springframework.stereotype.Component;

@Component
public class VideoEpisodeDanmakuOutboxAdapter implements VideoEpisodeDanmakuEventPort {
    private final RealtimeOutboxService outbox;

    public VideoEpisodeDanmakuOutboxAdapter(RealtimeOutboxService outbox) { this.outbox = outbox; }

    @Override
    public void created(long episodeId, VideoEpisodeDanmakuView view) {
        outbox.enqueue("DANMAKU", view.messageId(), RealtimeEventConsumer.DANMAKU_CREATED,
                new RealtimeEventPayloads.DanmakuCreated(episodeId, view));
    }
}
