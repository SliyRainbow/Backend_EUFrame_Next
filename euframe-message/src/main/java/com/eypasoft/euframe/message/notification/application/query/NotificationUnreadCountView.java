package com.eypasoft.euframe.message.notification.application.query;

/** Unread notification totals across all categories, inbox tabs, and interaction sub-categories. */
public record NotificationUnreadCountView(
        long total,
        long systemUnreadCount,
        long interactionsUnreadCount,
        long repliesUnreadCount,
        long mentionsUnreadCount,
        long likesUnreadCount
) {
    public NotificationUnreadCountView(long total, long systemUnreadCount, long interactionsUnreadCount) {
        this(total, systemUnreadCount, interactionsUnreadCount, 0, 0, 0);
    }
}
