package com.eypasoft.euframe.message.notification.application.query;

/** Per-user mute preferences for notification sub-categories and non-critical system alerts. */
public record NotificationPreferenceView(
        boolean muteReplies,
        boolean muteMentions,
        boolean muteLikes,
        boolean muteSystem
) {
    public static final NotificationPreferenceView DEFAULT =
            new NotificationPreferenceView(false, false, false, false);
}
