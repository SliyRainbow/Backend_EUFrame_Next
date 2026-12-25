package com.eypasoft.euframe.message.realtime.adapter.in.websocket;

import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.content.api.danmaku.VideoEpisodeAccessGuard;
import com.eypasoft.euframe.content.api.danmaku.VideoEpisodeDanmakuUseCase;
import jakarta.validation.Valid;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.stereotype.Controller;

import java.security.Principal;

/**
 * STOMP 实时弹幕入站适配器：完成会话主体解析与分集权限二次核验后委托内容域弹幕用例落库。
 */
@Controller
public class VideoEpisodeDanmakuSocketController {

    private final VideoEpisodeDanmakuUseCase danmaku;
    private final VideoEpisodeAccessGuard access;
    private final RuntimeSettingsProvider settings;

    public VideoEpisodeDanmakuSocketController(
            VideoEpisodeDanmakuUseCase danmaku,
            VideoEpisodeAccessGuard access,
            RuntimeSettingsProvider settings
    ) {
        this.danmaku = danmaku;
        this.access = access;
        this.settings = settings;
    }

    @MessageMapping("/video-episode.send.{episodeId}")
    public void send(
            @DestinationVariable long episodeId,
            @Valid VideoEpisodeDanmakuPayload payload,
            Principal principal
    ) {
        if (!settings.allowDanmaku() || principal == null) return;
        long userId;
        try {
            userId = Long.parseLong(principal.getName());
        } catch (NumberFormatException exception) {
            return;
        }
        if (!access.canAccess(userId, episodeId)) return;
        danmaku.save(episodeId, userId, payload.toCommand());
    }
}
