package com.eypasoft.euframe.message.notification.application.port.out;

import com.eypasoft.euframe.message.notification.application.query.NotificationView;

import java.util.List;

/** Persist delivery work in the caller's transaction; do not perform broker I/O here. */
public interface NotificationEventPort {
    void enqueueCreated(long userId, NotificationView notification);

    default void enqueueCreatedBatch(List<CreatedNotification> events) {
        if (events == null || events.isEmpty()) {
            return;
        }
        for (CreatedNotification event : events) {
            if (event != null) {
                enqueueCreated(event.userId(), event.notification());
            }
        }
    }

    record CreatedNotification(long userId, NotificationView notification) { }
}
