package com.eypasoft.euframe.message.realtime;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/** Bounded, at-least-once publisher. Database claims coordinate instances without a global Redis lock. */
@Component
public class RealtimeOutboxDispatcher {
    private static final Logger log = LoggerFactory.getLogger(RealtimeOutboxDispatcher.class);
    private static final int BATCH_SIZE = 100;
    private final RealtimeOutboxService outbox;
    private final RabbitTemplate rabbit;
    private final ObjectMapper json;
    private final Duration confirmTimeout;
    private final AtomicBoolean running = new AtomicBoolean();
    private volatile boolean busy;

    public RealtimeOutboxDispatcher(RealtimeOutboxService outbox, RabbitTemplate rabbit, ObjectMapper json,
                                   @Value("${app.messaging.outbox.confirm-timeout:PT5S}") Duration confirmTimeout) {
        if (confirmTimeout == null || confirmTimeout.isNegative() || confirmTimeout.isZero()
                || confirmTimeout.compareTo(Duration.ofSeconds(30)) > 0) {
            throw new IllegalArgumentException("outbox confirm timeout must be in (0, 30s]");
        }
        this.outbox = outbox;
        this.rabbit = rabbit;
        this.json = json;
        this.confirmTimeout = confirmTimeout;
    }

    public void dispatch() {
        if (!running.compareAndSet(false, true)) return;
        busy = false;
        try {
            List<RealtimeOutboxService.OutboxRecord> records = outbox.claimBatch(BATCH_SIZE);
            if (records.isEmpty()) return;
            List<PendingPublish> pending = new ArrayList<>(records.size());
            List<RealtimeOutboxService.OutboxRecord> published = new ArrayList<>(records.size());
            List<RealtimeOutboxService.FailedOutboxRecord> failedRecords = new ArrayList<>();
            for (int index = 0; index < records.size(); index++) {
                var record = records.get(index);
                if (Thread.currentThread().isInterrupted()) return; // Database leases recover unfinished claims.
                try {
                    CorrelationData correlation = new CorrelationData(record.id() + ":" + record.attempts());
                    rabbit.convertAndSend(RealtimeMessagingTopology.EXCHANGE, RealtimeMessagingTopology.ROUTING_KEY,
                            new RealtimeEvent(record.id(), record.eventType(), json.readTree(record.payload())), correlation);
                    pending.add(new PendingPublish(record, correlation));
                } catch (Exception exception) {
                    // A connection failure must not cause 100 consecutive connection attempts.
                    for (var unsent : records.subList(index, records.size())) {
                        recordFailure(failedRecords, unsent, exception);
                    }
                    break;
                }
            }
            if (!awaitConfirms(pending)) return;
            for (PendingPublish publish : pending) {
                CorrelationData correlation = publish.correlation();
                try {
                    CorrelationData.Confirm confirm = correlation.getFuture().getNow(null);
                    if (confirm == null) throw new TimeoutException("RabbitMQ batch confirm deadline exceeded");
                    if (!confirm.isAck()) throw new IllegalStateException("RabbitMQ rejected publication");
                    if (correlation.getReturned() != null) throw new IllegalStateException("RabbitMQ returned unroutable publication");
                    published.add(publish.record());
                } catch (Exception exception) {
                    recordFailure(failedRecords, publish.record(), exception);
                }
            }
            if (!settle(published, failedRecords)) return;
            busy = failedRecords.isEmpty();
        } catch (RuntimeException exception) {
            log.warn("Outbox dispatch failed; retrying after idle delay ({})", exception.getClass().getSimpleName());
        } finally {
            running.set(false);
        }
    }

    private boolean awaitConfirms(List<PendingPublish> pending) {
        if (pending.isEmpty()) return true;
        CompletableFuture<?>[] futures = pending.stream()
                .map(p -> p.correlation().getFuture()).toArray(CompletableFuture[]::new);
        try {
            CompletableFuture.allOf(futures).get(confirmTimeout.toNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException | ExecutionException ignored) {
            // Resolve individual outcomes, including ACKs in a partially failed batch.
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
        return true;
    }

    private void recordFailure(List<RealtimeOutboxService.FailedOutboxRecord> failedRecords,
                               RealtimeOutboxService.OutboxRecord record, Exception exception) {
        log.warn("Outbox publication failed eventId={} attempt={} cause={}",
                record.id(), record.attempts(), exception.getClass().getSimpleName());
        failedRecords.add(new RealtimeOutboxService.FailedOutboxRecord(record, exception));
    }

    private boolean settle(List<RealtimeOutboxService.OutboxRecord> published,
                           List<RealtimeOutboxService.FailedOutboxRecord> failedRecords) {
        if (published.isEmpty() && failedRecords.isEmpty()) return true;
        try {
            outbox.settleBatch(published, failedRecords);
            return true;
        } catch (RuntimeException persistenceFailure) {
            // Leave PROCESSING for lease recovery instead of crashing the scheduler loop.
            log.error("Cannot settle outbox batch published={} failed={} cause={}",
                    published.size(), failedRecords.size(), persistenceFailure.getClass().getSimpleName());
            return false;
        }
    }

    boolean hasWork() { return busy; }
    private record PendingPublish(RealtimeOutboxService.OutboxRecord record, CorrelationData correlation) { }
}
