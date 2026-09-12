package com.eypasoft.euframe.content.application;

import com.eypasoft.euframe.common.service.BusinessClock;
import com.eypasoft.euframe.common.service.ScheduledTaskRunner;
import com.eypasoft.euframe.content.application.port.out.ArticleViewPersistencePort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;

class ArticleViewServiceTest {

    /** 固定成一个与 JVM 当前日期无关的值：断言必须体现「用的是业务时钟」而不是碰巧相等。 */
    private static final LocalDate BUSINESS_TODAY = LocalDate.of(2026, 3, 1);

    private final ArticleViewPersistencePort views = mock(ArticleViewPersistencePort.class);
    private final BusinessClock clock = mock(BusinessClock.class);
    private final ScheduledTaskRunner taskLock = mock(ScheduledTaskRunner.class);
    private final ArticleViewService service = new ArticleViewService(views, clock, taskLock);

    ArticleViewServiceTest() {
        org.mockito.Mockito.doAnswer(invocation -> {
            ((Runnable) invocation.getArgument(2)).run();
            return true;
        }).when(taskLock).tryRun(any(), any(), any(Runnable.class));
    }

    @BeforeEach
    void stubBusinessClock() {
        when(clock.today()).thenReturn(BUSINESS_TODAY);
    }

    @Test
    void recordsValidViewWithBusinessToday() {
        service.recordView(7L, "u42");

        verify(views).recordViewIfNew(eq(7L), eq("u42"), eq(BUSINESS_TODAY));
    }

    @Test
    void skipsBlankViewKeyAndInvalidArticleId() {
        service.recordView(7L, null);
        service.recordView(7L, " ");
        service.recordView(0L, "u42");

        verify(views, never()).recordViewIfNew(anyLong(), any(), any());
    }

    @Test
    void purgeKeepsMarksOfTodayAndYesterday() {
        service.purgeStaleViewMarks();

        verify(views).purgeViewMarksBefore(eq(BUSINESS_TODAY.minusDays(1)));
    }

    /**
     * 清理 cutoff 必须与写入日期同源。否则在业务时区与 JVM 时区不一致的部署里
     * （例如容器按 UTC 运行而业务日历是 Asia/Shanghai），凌晨的清理任务会删掉
     * 业务上仍算「今天」的去重标记，同一访客当天可以重复计数。
     */
    @Test
    void purgeCutoffIsDerivedFromTheSameClockAsWrites() {
        service.recordView(7L, "u42");
        service.purgeStaleViewMarks();

        verify(views).recordViewIfNew(eq(7L), eq("u42"), eq(BUSINESS_TODAY));
        verify(views).purgeViewMarksBefore(eq(BUSINESS_TODAY.minusDays(1)));
    }
}
