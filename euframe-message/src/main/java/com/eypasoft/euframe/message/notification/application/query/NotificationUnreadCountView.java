package com.eypasoft.euframe.message.notification.application.query;

/** Unread notification totals across all categories and each inbox tab. */
public record NotificationUnreadCountView(
        long total,
        long systemUnreadCount,
        long interactionsUnreadCount
) {
}
