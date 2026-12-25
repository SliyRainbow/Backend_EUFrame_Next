package com.eypasoft.euframe.content.api.danmaku;

/**
 * 视频分集访问权限守卫契约，供弹幕与在看统计在 HTTP 及 STOMP 通道统一判定查看者分级权限。
 */
public interface VideoEpisodeAccessGuard {
    boolean canAccess(Long userId, Long episodeId);
}
