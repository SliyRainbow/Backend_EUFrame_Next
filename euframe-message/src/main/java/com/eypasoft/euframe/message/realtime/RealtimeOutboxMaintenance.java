package com.eypasoft.euframe.message.realtime;

import lombok.extern.slf4j.Slf4j;
import com.eypasoft.euframe.common.service.ScheduledTaskRunner;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

@Slf4j
@Component
public class RealtimeOutboxMaintenance {

    private static final int BATCH_SIZE = 1_000;

    private final RealtimeOutboxService outbox;
    private final Duration publishedRetention;
    private final int maxBatches;
    private final ScheduledTaskRunner taskLock;

    public RealtimeOutboxMaintenance(
            RealtimeOutboxService outbox,
            @Value("${app.messaging.outbox.published-retention:P7D}") Duration publishedRetention,
            @Value("${app.messaging.outbox.cleanup-max-batches:100}") int maxBatches,
            ScheduledTaskRunner taskLock
    ) {
        if (publishedRetention == null
                || publishedRetention.compareTo(Duration.ofHours(1)) < 0
                || publishedRetention.compareTo(Duration.ofDays(365)) > 0) {
            throw new IllegalArgumentException("published outbox retention must be between 1 hour and 365 days");
        }
        this.outbox = outbox;
        this.publishedRetention = publishedRetention;
        this.maxBatches = Math.max(1, Math.min(maxBatches, 1_000));
        this.taskLock = taskLock;
    }

    @Scheduled(cron = "${app.messaging.outbox.cleanup-cron:0 15 3 * * *}")
    public void cleanupPublishedEvents() {
        taskLock.tryRun("message:outbox-cleanup", Duration.ofHours(2), this::cleanupBatch);
    }

    private void cleanupBatch() {
        Instant cutoff = Instant.now().minus(publishedRetention);
        int total = 0;
        for (int batch = 0; batch < maxBatches; batch++) {
            int deleted = outbox.deletePublishedBefore(cutoff, BATCH_SIZE);
            total += deleted;
            if (deleted < BATCH_SIZE) break;
        }
        if (total > 0) log.info("Deleted {} published realtime outbox events", total);
    }
}
