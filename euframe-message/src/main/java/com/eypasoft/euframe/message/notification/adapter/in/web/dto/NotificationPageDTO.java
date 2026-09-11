package com.eypasoft.euframe.message.notification.adapter.in.web.dto;

import java.util.List;

/** 通知列表按 id 倒序 keyset 翻页；nextCursor 为下一页起点（null 表示到底）。 */
public record NotificationPageDTO(List<NotificationDTO> list, Long nextCursor, boolean hasMore, long unreadCount) {
    public NotificationPageDTO { list = List.copyOf(list); }
}
