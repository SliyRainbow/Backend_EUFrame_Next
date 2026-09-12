package com.eypasoft.euframe.message.realtime;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

import java.time.Duration;
import java.time.Instant;

/** Adaptive trigger for outbox dispatch: busy queues stay responsive, idle queues back off. */
@Configuration
public class RealtimeOutboxSchedulingConfiguration implements SchedulingConfigurer {

    private final RealtimeOutboxDispatcher dispatcher;
    private final Duration busyDelay;
    private final Duration idleDelay;
    private final Duration initialDelay;

    public RealtimeOutboxSchedulingConfiguration(
            RealtimeOutboxDispatcher dispatcher,
            @Value("${app.messaging.outbox.busy-delay-ms:100}") long busyDelayMs,
            @Value("${app.messaging.outbox.idle-delay-ms:1500}") long idleDelayMs,
            @Value("${app.messaging.outbox.initial-delay-ms:3000}") long initialDelayMs
    ) {
        this.dispatcher = dispatcher;
        this.busyDelay = bounded("busy", busyDelayMs, 25, 10_000);
        this.idleDelay = bounded("idle", idleDelayMs, 100, 60_000);
        this.initialDelay = bounded("initial", initialDelayMs, 0, 300_000);
    }

    @Override
    public void configureTasks(ScheduledTaskRegistrar registrar) {
        registrar.addTriggerTask(dispatcher::dispatch, context -> {
            Instant lastCompletion = context.lastCompletion();
            if (lastCompletion == null) return Instant.now().plus(initialDelay);
            Duration delay = dispatcher.lastBatchSize() > 0 ? busyDelay : idleDelay;
            return lastCompletion.plus(delay);
        });
    }

    private static Duration bounded(String name, long value, long min, long max) {
        if (value < min || value > max) {
            throw new IllegalArgumentException(name + " outbox delay must be between " + min + " and " + max + " ms");
        }
        return Duration.ofMillis(value);
    }
}
