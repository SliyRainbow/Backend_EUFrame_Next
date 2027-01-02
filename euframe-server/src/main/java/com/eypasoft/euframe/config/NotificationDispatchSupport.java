package com.eypasoft.euframe.config;

import com.eypasoft.euframe.message.notification.application.NotificationService;
import com.eypasoft.euframe.message.notification.application.port.out.NotificationPersistencePort.NewNotification;

import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/**
 * Package-private helper centralizing after-commit single and batch notification dispatch
 * across {@code com.eypasoft.euframe.config} notification adapters.
 */
final class NotificationDispatchSupport {

    private NotificationDispatchSupport() {
    }

    static <T> void publishOne(
            NotificationService notifications,
            AfterCommitSideEffects sideEffects,
            String operation,
            T item,
            Function<T, NewNotification> mapper) {
        if (item == null) {
            return;
        }
        sideEffects.run(operation, () -> {
            NewNotification record = mapper.apply(item);
            if (record == null) {
                return;
            }
            notifications.record(
                    record.userId(),
                    record.type(),
                    record.actorId(),
                    record.targetType(),
                    record.targetId(),
                    record.payload(),
                    record.dedupeKey());
        });
    }

    static <T> void publishBatch(
            NotificationService notifications,
            AfterCommitSideEffects sideEffects,
            String operation,
            List<T> batch,
            Function<T, NewNotification> mapper) {
        if (batch == null || batch.isEmpty()) {
            return;
        }
        List<NewNotification> records = List.copyOf(batch.stream()
                .filter(Objects::nonNull)
                .map(mapper)
                .filter(Objects::nonNull)
                .toList());
        if (records.isEmpty()) {
            return;
        }
        sideEffects.run(operation, () -> notifications.recordBatch(records));
    }
}
