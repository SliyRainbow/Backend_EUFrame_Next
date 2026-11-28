package com.eypasoft.euframe.message.notification.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.response.ApiData;
import com.eypasoft.euframe.common.security.AuthenticatedUser;
import com.eypasoft.euframe.message.notification.application.query.NotificationPageView;
import com.eypasoft.euframe.message.notification.application.NotificationService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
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
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return new ApiData<>(notifications.list(requireUserId(user), cursor, size));
    }

    @GetMapping(value = "/unread", produces = "application/json")
    public ApiData<Map<String, Long>> unreadCount(@AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(Map.of("total", notifications.unreadCount(requireUserId(user))));
    }

    @PostMapping(value = "/{id}/read", produces = "application/json")
    public ApiData<Map<String, Integer>> markRead(
            @PathVariable @Positive long id,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return new ApiData<>(Map.of("updated", notifications.markRead(requireUserId(user), id)));
    }

    @PostMapping(value = "/read", produces = "application/json")
    public ApiData<Map<String, Integer>> markAllRead(@AuthenticationPrincipal AuthenticatedUser user) {
        return new ApiData<>(Map.of("updated", notifications.markAllRead(requireUserId(user))));
    }

    private static long requireUserId(AuthenticatedUser user) {
        if (user == null || user.getId() == null || user.getId() <= 0) {
            throw new BusinessException(401, "请先登录");
        }
        return user.getId();
    }
}
