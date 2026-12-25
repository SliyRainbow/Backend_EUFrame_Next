package com.eypasoft.euframe.message.realtime.adapter.out.outbox;

import com.eypasoft.euframe.content.api.danmaku.VideoEpisodeDanmakuEventPort;
import com.eypasoft.euframe.content.api.danmaku.VideoEpisodeDanmakuView;
import com.eypasoft.euframe.message.realtime.RealtimeEventConsumer;
import com.eypasoft.euframe.message.realtime.RealtimeEventPayloads;
import com.eypasoft.euframe.message.realtime.RealtimeOutboxService;
import org.springframework.stereotype.Component;

/**
 * 视频分集弹幕实时广播出站适配器：在业务事务内将新建弹幕事件投递至事务发件箱。
 */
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
