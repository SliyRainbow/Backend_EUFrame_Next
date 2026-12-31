package com.eypasoft.euframe.message.notification.adapter.in.web;

import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedPrincipals;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.message.notification.application.NotificationCategory;
import com.eypasoft.euframe.message.notification.application.NotificationService;
import com.eypasoft.euframe.message.notification.application.query.NotificationPageView;
import com.eypasoft.euframe.message.notification.application.query.NotificationPreferenceView;
import com.eypasoft.euframe.message.notification.application.query.NotificationUnreadCountView;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 站内通知（消息中心"通知"tab）。整个 /api/v1/messages/** 前缀已要求登录。 */
@RestController
@RequestMapping("/api/v1/messages/notifications")
@Validated
public class NotificationController {
    private final NotificationService notifications;

    public NotificationController(NotificationService notifications) {
        this.notifications = notifications;
    }

    @GetMapping(produces = "application/json")
    public ApiData<NotificationPageView> list(
            @RequestParam(required = false) @Positive Long cursor,
            @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size,
            @RequestParam(required = false) @Size(max = 32) String category,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return new ApiData<>(notifications.list(
                AuthenticatedPrincipals.requirePositiveUserId(user, "请先登录"),
                cursor,
                size,
                NotificationCategory.parse(category)));
    }

    @GetMapping(value = "/unread", produces = "application/json")
    public ApiData<NotificationUnreadCountView> unreadCount(@AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(notifications.unreadCounts(AuthenticatedPrincipals.requirePositiveUserId(user, "请先登录")));
    }

    @PostMapping(value = "/{id}/read", produces = "application/json")
    public ApiData<Map<String, Integer>> markRead(
            @PathVariable @Positive long id,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return new ApiData<>(Map.of("updated", notifications.markRead(AuthenticatedPrincipals.requirePositiveUserId(user, "请先登录"), id)));
    }

    @PostMapping(value = "/read", produces = "application/json")
    public ApiData<Map<String, Integer>> markAllRead(
            @RequestParam(required = false) @Size(max = 32) String category,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return new ApiData<>(Map.of("updated", notifications.markAllRead(
                AuthenticatedPrincipals.requirePositiveUserId(user, "请先登录"),
                NotificationCategory.parse(category))));
    }

    @GetMapping(value = "/preferences", produces = "application/json")
    public ApiData<NotificationPreferenceView> preferences(@AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(notifications.getPreferences(
                AuthenticatedPrincipals.requirePositiveUserId(user, "请先登录")));
    }

    @PutMapping(value = "/preferences", produces = "application/json")
    public ApiData<NotificationPreferenceView> updatePreferences(
            @RequestBody(required = false) UpdateNotificationPreferencesRequest request,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        long userId = AuthenticatedPrincipals.requirePositiveUserId(user, "请先登录");
        return new ApiData<>(notifications.updatePreferences(
                userId,
                request == null ? null : request.muteReplies(),
                request == null ? null : request.muteMentions(),
                request == null ? null : request.muteLikes(),
                request == null ? null : request.muteSystem()));
    }
}
