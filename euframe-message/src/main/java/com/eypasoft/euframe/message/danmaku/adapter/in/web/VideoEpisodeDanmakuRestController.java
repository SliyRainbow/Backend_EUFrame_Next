package com.eypasoft.euframe.message.danmaku.adapter.in.web;

import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.message.danmaku.application.VideoEpisodeAccessGuard;
import com.eypasoft.euframe.message.danmaku.application.query.VideoEpisodeDanmakuPage;
import com.eypasoft.euframe.message.danmaku.application.port.in.VideoEpisodeDanmakuUseCase;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Validated
@RequestMapping("/api/v1/content/videos/episodes")
public class VideoEpisodeDanmakuRestController {

    private final VideoEpisodeDanmakuUseCase danmaku;
    private final VideoEpisodeAccessGuard access;

    public VideoEpisodeDanmakuRestController(VideoEpisodeDanmakuUseCase danmaku, VideoEpisodeAccessGuard access) {
        this.danmaku = danmaku;
        this.access = access;
    }

    @GetMapping(value = "/{episodeId}/danmaku", produces = "application/json")
    public ApiData<VideoEpisodeDanmakuPage> history(
            @PathVariable long episodeId,
            @AuthenticationPrincipal AuthenticatedUser viewer,
            @RequestParam(defaultValue = "") String cursor,
            @RequestParam(defaultValue = "200") @Min(1) @Max(VideoEpisodeDanmakuUseCase.MAX_HISTORY_PAGE_SIZE) int limit,
            @RequestParam(required = false) @Min(0) Long fromMs,
            @RequestParam(required = false) @Min(1) @Max(Integer.MAX_VALUE) Long toMs
    ) {
        // 端点 permitAll，登录用户的分级（角色/通行证）靠 principal 解析；游客传 null 走访客分级。
        // 早前这里写死 null，导致持通行证的登录用户也被当访客而看不到分级受限分集的弹幕。
        if (!access.canAccess(viewer == null ? null : viewer.getId(), episodeId)) {
            throw new com.eypasoft.euframe.common.exception.BusinessException(404, "视频分集不存在或不可访问");
        }
        if (fromMs == null && toMs == null) return new ApiData<>(danmaku.historyPage(episodeId, cursor, limit));
        if (fromMs == null || toMs == null || toMs <= fromMs || toMs - fromMs > 300_000) {
            throw new com.eypasoft.euframe.common.exception.BusinessException(400, "弹幕时间窗口必须在五分钟以内");
        }
        return new ApiData<>(danmaku.historyWindow(episodeId, cursor, limit, fromMs, toMs));
    }
}
