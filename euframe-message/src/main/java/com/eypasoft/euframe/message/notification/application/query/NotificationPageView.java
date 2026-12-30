package com.eypasoft.euframe.message.notification.application.query;

import java.util.List;

/** Descending keyset page. A null nextCursor means there is no following page. */
public record NotificationPageView(
        List<NotificationView> list,
        String nextCursor,
        boolean hasMore,
        long unreadCount,
        long systemUnreadCount,
        long interactionsUnreadCount
) {
    public NotificationPageView {
        list = List.copyOf(list);
    }
}
