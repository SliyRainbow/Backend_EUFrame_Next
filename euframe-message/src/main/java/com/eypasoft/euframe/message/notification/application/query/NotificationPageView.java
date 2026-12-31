package com.eypasoft.euframe.message.notification.application.query;

import java.util.List;

/** Descending keyset page. A null nextCursor means there is no following page. */
public record NotificationPageView(
        List<NotificationView> list,
        String nextCursor,
        boolean hasMore,
        long unreadCount,
        long systemUnreadCount,
        long interactionsUnreadCount,
        long repliesUnreadCount,
        long mentionsUnreadCount,
        long likesUnreadCount
) {
    public NotificationPageView {
        list = List.copyOf(list);
    }

    public NotificationPageView(
            List<NotificationView> list,
            String nextCursor,
            boolean hasMore,
            long unreadCount,
            long systemUnreadCount,
            long interactionsUnreadCount
    ) {
        this(list, nextCursor, hasMore, unreadCount, systemUnreadCount, interactionsUnreadCount, 0, 0, 0);
    }
}
