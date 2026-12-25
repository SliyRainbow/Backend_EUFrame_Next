package com.eypasoft.euframe.content.danmaku.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.content.api.danmaku.VideoEpisodeAccessGuard;
import com.eypasoft.euframe.content.api.danmaku.VideoEpisodePresencePort;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 视频分集实时在看人数查询控制器；按登录或游客身份校验分集访问权限后读取在线计数。
 */
@RestController
@RequestMapping("/api/v1/content/videos/episodes")
public class VideoEpisodeWatchStatsController {

    private final VideoEpisodePresencePort presence;
    private final VideoEpisodeAccessGuard access;

    public VideoEpisodeWatchStatsController(VideoEpisodePresencePort presence, VideoEpisodeAccessGuard access) {
        this.presence = presence;
        this.access = access;
    }

    @GetMapping(value = "/{episodeId}/watching", produces = "application/json")
    public ApiData<WatchingView> watching(
            @PathVariable long episodeId,
            @AuthenticationPrincipal AuthenticatedUser viewer
    ) {
        if (!access.canAccess(viewer == null ? null : viewer.getId(), episodeId)) {
            throw new BusinessException(404, "Video episode does not exist or is not accessible");
        }
        return new ApiData<>(new WatchingView(presence.countWatching(episodeId)));
    }

    public record WatchingView(int watching) { }
}
