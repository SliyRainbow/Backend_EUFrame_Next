package com.eypasoft.euframe.message.realtime;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RealtimeOutboxMaintenanceTest {

    @Test
    void deletesPublishedEventsInBoundedBatches() {
        RealtimeOutboxService outbox = mock(RealtimeOutboxService.class);
        when(outbox.deletePublishedBefore(any(Instant.class), eq(1_000)))
                .thenReturn(1_000)
                .thenReturn(25);
        RealtimeOutboxMaintenance maintenance = new RealtimeOutboxMaintenance(
                outbox, Duration.ofDays(7), 100);

        maintenance.cleanupPublishedEvents();

        verify(outbox, org.mockito.Mockito.times(2))
                .deletePublishedBefore(any(Instant.class), eq(1_000));
    }
}
