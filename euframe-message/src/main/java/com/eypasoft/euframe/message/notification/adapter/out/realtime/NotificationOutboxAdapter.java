package com.eypasoft.euframe.message.notification.adapter.out.realtime;

import com.eypasoft.euframe.message.notification.application.port.out.NotificationEventPort;
import com.eypasoft.euframe.message.notification.application.query.NotificationView;
import com.eypasoft.euframe.message.realtime.RealtimeEventConsumer;
import com.eypasoft.euframe.message.realtime.RealtimeEventPayloads;
import com.eypasoft.euframe.message.realtime.RealtimeOutboxService;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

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

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueueCreatedBatch(List<CreatedNotification> events) {
        if (events == null || events.isEmpty()) {
            return;
        }
        List<RealtimeOutboxService.NewOutboxEvent> batch = new ArrayList<>(events.size());
        for (CreatedNotification event : events) {
            if (event == null || event.notification() == null) {
                continue;
            }
            batch.add(new RealtimeOutboxService.NewOutboxEvent(
                    "NOTIFICATION",
                    event.notification().id(),
                    RealtimeEventConsumer.NOTIFICATION_CREATED,
                    new RealtimeEventPayloads.NotificationCreated(event.userId(), event.notification())));
        }
        if (!batch.isEmpty()) {
            outbox.enqueueBatch(batch);
        }
    }
}
