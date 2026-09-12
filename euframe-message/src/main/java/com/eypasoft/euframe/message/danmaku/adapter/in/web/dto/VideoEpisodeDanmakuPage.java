package com.eypasoft.euframe.message.danmaku.adapter.in.web.dto;

import java.util.List;

/**
 * 游标分页的弹幕历史。游标由服务端生成，客户端只需原样传回 nextCursor。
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
