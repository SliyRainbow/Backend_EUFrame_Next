package com.eypasoft.euframe.content.api.danmaku;

/**
 * 视频分集弹幕创建事件发布端口；在弹幕落库的同一数据库事务内写入实时发件箱。
 */
public interface VideoEpisodeDanmakuEventPort {
    void created(long episodeId, VideoEpisodeDanmakuView view);
}
