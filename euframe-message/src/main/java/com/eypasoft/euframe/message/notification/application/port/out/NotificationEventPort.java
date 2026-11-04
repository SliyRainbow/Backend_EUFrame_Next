package com.eypasoft.euframe.message.notification.application.port.out;

import com.eypasoft.euframe.message.notification.application.query.NotificationView;

/** Persist delivery work in the caller's transaction; do not perform broker I/O here. */
public interface NotificationEventPort {
    void enqueueCreated(long userId, NotificationView notification);
}
