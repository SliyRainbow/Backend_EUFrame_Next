package com.eypasoft.euframe.message.realtime;

import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.TriggerContext;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ScheduledFuture;

/** Network publication never occupies the maintenance or WebSocket scheduler. */
final class RealtimeOutboxSchedule implements AutoCloseable {
    private final TaskScheduler scheduler;
    private final RealtimeOutboxDispatcher dispatcher;
    private final Duration busyDelay;
    private final Duration idleDelay;
    private final Duration initialDelay;
    private ScheduledFuture<?> future;

    RealtimeOutboxSchedule(TaskScheduler scheduler, RealtimeOutboxDispatcher dispatcher,
                          Duration busyDelay, Duration idleDelay, Duration initialDelay) {
        if (busyDelay.compareTo(Duration.ofMillis(25)) < 0 || busyDelay.compareTo(Duration.ofSeconds(10)) > 0
                || idleDelay.compareTo(busyDelay) < 0 || idleDelay.compareTo(Duration.ofMinutes(1)) > 0
                || initialDelay.isNegative() || initialDelay.compareTo(Duration.ofMinutes(5)) > 0) {
            throw new IllegalArgumentException("invalid outbox delays: 25ms <= busy <= 10s; busy <= idle <= 60s; initial in [0,5m]");
        }
        this.scheduler = scheduler;
        this.dispatcher = dispatcher;
        this.busyDelay = busyDelay;
        this.idleDelay = idleDelay;
        this.initialDelay = initialDelay;
    }

    public void start() { future = scheduler.schedule(dispatcher::dispatch, this::nextExecution); }

    Instant nextExecution(TriggerContext context) {
        if (context.lastCompletion() == null) return context.getClock().instant().plus(initialDelay);
        return context.lastCompletion().plus(dispatcher.hasWork() ? busyDelay : idleDelay);
    }

    @Override public void close() { if (future != null) future.cancel(true); }
}
