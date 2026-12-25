package com.eypasoft.euframe.content.danmaku.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.content.api.danmaku.VideoEpisodeAccessGuard;
import com.eypasoft.euframe.content.api.danmaku.VideoEpisodeDanmakuPage;
import com.eypasoft.euframe.content.api.danmaku.VideoEpisodeDanmakuUseCase;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 视频分集弹幕历史查询控制器；支持公开访问，同时根据已认证主体解析内容通行证与年龄分级权限。
 */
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
        if (!access.canAccess(viewer == null ? null : viewer.getId(), episodeId)) {
            throw new BusinessException(404, "视频分集不存在或不可访问");
        }
        if (fromMs == null && toMs == null) return new ApiData<>(danmaku.historyPage(episodeId, cursor, limit));
        if (fromMs == null || toMs == null || toMs <= fromMs || toMs - fromMs > 300_000) {
            throw new BusinessException(400, "弹幕时间窗口必须在五分钟以内");
        }
        return new ApiData<>(danmaku.historyWindow(episodeId, cursor, limit, fromMs, toMs));
    }
}
