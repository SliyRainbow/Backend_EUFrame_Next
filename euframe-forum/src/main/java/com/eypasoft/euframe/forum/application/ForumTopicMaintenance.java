package com.eypasoft.euframe.forum.application;

import com.eypasoft.euframe.common.service.BusinessClock;
import com.eypasoft.euframe.common.service.ScheduledTaskRunner;
import com.eypasoft.euframe.forum.application.port.out.ForumTopicPersistencePort;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;

/** Bounded maintenance batches; the persistence adapter owns hot-score cursor progress. */
@Component
public class ForumTopicMaintenance {
    private final ForumTopicPersistencePort topics;
    private final BusinessClock clock;
    private final ScheduledTaskRunner tasks;

    public ForumTopicMaintenance(ForumTopicPersistencePort topics, BusinessClock clock, ScheduledTaskRunner tasks) {
        this.topics = topics;
        this.clock = clock;
        this.tasks = tasks;
    }

    /** Retain today and yesterday's view-deduplication marks, checking once per minute by default. */
    @Scheduled(fixedDelayString = "${app.forum.view-dedup-cleanup-delay-ms:60000}")
    public void purgeStaleViewMarks() {
        tasks.tryRun("forum:view-dedup-cleanup", Duration.ofMinutes(10),
                () -> topics.purgeViewMarksBefore(clock.today().minusDays(1)));
    }

    /** One resumable batch per tick; the adapter waits ten minutes between completed cycles. */
    @Scheduled(fixedDelayString = "${app.forum.hot-score-refresh-ms:30000}", initialDelay = 60_000)
    public void refreshHotScores() {
        tasks.tryRun("forum:hot-score-refresh", Duration.ofMinutes(15), topics::syncAllHotScores);
    }
}
