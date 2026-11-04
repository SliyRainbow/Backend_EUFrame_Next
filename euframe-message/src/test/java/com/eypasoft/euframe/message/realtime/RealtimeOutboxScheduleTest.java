package com.eypasoft.euframe.message.realtime;

import org.junit.jupiter.api.Test;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.support.SimpleTriggerContext;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RealtimeOutboxScheduleTest {
    @Test
    void firstIdleAndBusyTicksUseTheConfiguredDelaysAndTheSchedulerClock() {
        Instant now = Instant.parse("2026-09-12T12:00:00Z");
        var dispatcher = mock(RealtimeOutboxDispatcher.class);
        var schedule = new RealtimeOutboxSchedule(mock(TaskScheduler.class), dispatcher,
                Duration.ofMillis(100), Duration.ofMillis(1500), Duration.ofSeconds(3));
        var context = new SimpleTriggerContext(Clock.fixed(now, ZoneOffset.UTC));
        assertThat(schedule.nextExecution(context)).isEqualTo(now.plusSeconds(3));
        context.update(now, now, now.plusSeconds(1));
        assertThat(schedule.nextExecution(context)).isEqualTo(now.plusMillis(2500));
        when(dispatcher.hasWork()).thenReturn(true);
        assertThat(schedule.nextExecution(context)).isEqualTo(now.plusMillis(1100));
    }

    @Test
    void refusesConfigurationThatWouldPollFasterWhenIdle() {
        assertThatIllegalArgumentException().isThrownBy(() -> new RealtimeOutboxSchedule(
                mock(TaskScheduler.class), mock(RealtimeOutboxDispatcher.class),
                Duration.ofSeconds(2), Duration.ofSeconds(1), Duration.ZERO));
    }
}
