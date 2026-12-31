package com.eypasoft.euframe.message.notification.adapter.in.web;

/** Request payload for updating per-user notification mute preferences. */
public record UpdateNotificationPreferencesRequest(
        Boolean muteReplies,
        Boolean muteMentions,
        Boolean muteLikes,
        Boolean muteSystem
) {
}
