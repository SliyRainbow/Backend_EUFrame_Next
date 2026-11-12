package com.eypasoft.euframe;

import com.eypasoft.euframe.commerce.order.application.port.out.OrderNotificationPort;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderNotificationPort.Event;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderNotificationPort.OrderNotice;
import com.eypasoft.euframe.message.notification.application.NotificationService;
import com.eypasoft.euframe.user.identity.adapter.in.web.dto.RegisterRequest;
import com.eypasoft.euframe.user.identity.application.AuthService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Cross-module event compatibility through the real composition root and migrated database. */
class CommerceNotificationIntegrationTest extends ApplicationHttpTestSupport {
    @Test
    void everyCommerceEventPersistsOnceThroughTheConfiguredNotificationBridge(
            @Autowired AuthService auth, @Autowired OrderNotificationPort publisher,
            @Autowired NotificationService notifications) {
        var registration = new RegisterRequest();
        registration.setUsername("notificationcontract");
        registration.setEmail("notificationcontract@example.test");
        registration.setPassword("Password1234");
        long userId = auth.register(registration.toCommand()).id();
        for (Event event : Event.values()) {
            var notice = new OrderNotice(userId, 7L, "fixture", event, Map.of(), "type-contract:" + event.name());
            long before = notifications.unreadCount(userId);
            publisher.publish(notice);
            assertThat(notifications.unreadCount(userId)).as(event.name()).isEqualTo(before + 1);
            publisher.publish(notice);
            assertThat(notifications.unreadCount(userId)).as("duplicate %s", event).isEqualTo(before + 1);
        }
    }
}
