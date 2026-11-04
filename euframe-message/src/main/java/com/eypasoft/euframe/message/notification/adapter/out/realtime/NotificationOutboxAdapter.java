package com.eypasoft.euframe.message.notification.adapter.out.realtime;

import com.eypasoft.euframe.message.notification.application.port.out.NotificationEventPort;
import com.eypasoft.euframe.message.notification.application.query.NotificationView;
import com.eypasoft.euframe.message.realtime.RealtimeEventConsumer;
import com.eypasoft.euframe.message.realtime.RealtimeEventPayloads;
import com.eypasoft.euframe.message.realtime.RealtimeOutboxService;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
public class NotificationOutboxAdapter implements NotificationEventPort {
    private final RealtimeOutboxService outbox;

    public NotificationOutboxAdapter(RealtimeOutboxService outbox) {
        this.outbox = outbox;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueueCreated(long userId, NotificationView notification) {
        outbox.enqueue("NOTIFICATION", notification.id(), RealtimeEventConsumer.NOTIFICATION_CREATED,
                new RealtimeEventPayloads.NotificationCreated(userId, notification));
    }
}
