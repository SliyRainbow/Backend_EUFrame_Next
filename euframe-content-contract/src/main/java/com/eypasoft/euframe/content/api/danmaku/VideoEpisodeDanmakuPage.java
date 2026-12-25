package com.eypasoft.euframe.content.api.danmaku;

import java.util.List;

/**
 * 基于时间轴游标分页的视频分集弹幕历史视图；游标由服务端生成，客户端原样回传 {@code nextCursor}。
 */
public record VideoEpisodeDanmakuPage(
        List<VideoEpisodeDanmakuView> items,
        String nextCursor,
        boolean hasMore
) {
    public VideoEpisodeDanmakuPage {
        items = List.copyOf(items == null ? List.of() : items);
    }
}
