package com.eypasoft.euframe.content.application;

import com.eypasoft.euframe.common.service.BusinessClock;
import com.eypasoft.euframe.common.service.ScheduledTaskRunner;
import com.eypasoft.euframe.content.application.port.out.ArticleTrendingScorePort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ArticleTrendingScoreRefreshServiceTest {

    private static final LocalDate DAY_ONE = LocalDate.of(2026, 6, 20);
    private static final LocalDate DAY_TWO = LocalDate.of(2026, 6, 21);

    private final ArticleTrendingScorePort scores = mock(ArticleTrendingScorePort.class);
    private final BusinessClock clock = mock(BusinessClock.class);
    private final ScheduledTaskRunner taskLock = mock(ScheduledTaskRunner.class);
    private final ArticleTrendingScoreRefreshService service =
            new ArticleTrendingScoreRefreshService(scores, clock, taskLock);

    ArticleTrendingScoreRefreshServiceTest() {
        doAnswer(invocation -> {
            ((Runnable) invocation.getArgument(2)).run();
            return true;
        }).when(taskLock).tryRun(any(), any(), any(Runnable.class));
    }

    @BeforeEach
    void stubClock() {
        when(clock.today()).thenReturn(DAY_ONE);
    }

    @Test
    void scheduledRefreshRunsUnderDistributedTaskLockWithBusinessToday() {
        service.refreshScheduled();

        verify(taskLock).tryRun(eq(ArticleTrendingScoreRefreshService.TASK_KEY),
                eq(ArticleTrendingScoreRefreshService.LOCK_TTL), any(Runnable.class));
        verify(scores).refreshAll(eq(DAY_ONE));
    }

    @Test
    void dayRolloverCheckSkipsSameDayAndTriggersOnNextBusinessDay() {
        service.refreshScheduled();
        service.refreshOnDayRollover();

        verify(scores, times(1)).refreshAll(eq(DAY_ONE));

        when(clock.today()).thenReturn(DAY_TWO);
        service.refreshOnDayRollover();

        verify(scores, times(1)).refreshAll(eq(DAY_TWO));
    }
}
