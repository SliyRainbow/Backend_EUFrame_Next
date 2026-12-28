package com.eypasoft.euframe.content.application;

import com.eypasoft.euframe.common.service.BusinessClock;
import com.eypasoft.euframe.common.service.ScheduledTaskRunner;
import com.eypasoft.euframe.content.application.port.out.ArticleTrendingScorePort;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDate;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 作品物化热度投影表的定时刷新调度器。
 *
 * <p>按可配置间隔周期性重算近期浏览与历史热度分，并在 {@link BusinessClock} 跨业务日界线时及时补刷，
 * 由 {@link ScheduledTaskRunner} 保证多实例部署下同一时刻仅单个实例执行刷新。</p>
 */
@Service
public class ArticleTrendingScoreRefreshService {

    static final String TASK_KEY = "content:trending-score-refresh";
    static final Duration LOCK_TTL = Duration.ofMinutes(10);

    private final ArticleTrendingScorePort scores;
    private final BusinessClock clock;
    private final ScheduledTaskRunner taskLock;
    private final AtomicReference<LocalDate> lastRefreshedDay = new AtomicReference<>();

    public ArticleTrendingScoreRefreshService(ArticleTrendingScorePort scores,
                                              BusinessClock clock,
                                              ScheduledTaskRunner taskLock) {
        this.scores = scores;
        this.clock = clock;
        this.taskLock = taskLock;
    }

    /** 按可配置间隔（默认 5 分钟）全量分批刷新热度投影表。 */
    @Scheduled(
            fixedDelayString = "${app.content.trending-score-refresh-delay-ms:300000}",
            initialDelayString = "${app.content.trending-score-refresh-initial-delay-ms:30000}"
    )
    public void refreshScheduled() {
        runLockedRefresh(clock.today());
    }

    /** 轻量轮询业务日历：仅在跨业务日（或首次未刷新）时触发一次刷新。 */
    @Scheduled(fixedDelayString = "${app.content.trending-score-rollover-check-delay-ms:60000}")
    public void refreshOnDayRollover() {
        LocalDate today = clock.today();
        if (!today.equals(lastRefreshedDay.get())) {
            runLockedRefresh(today);
        }
    }

    /** 按当前业务日期立即刷新（供管理操作或测试显式触发）。 */
    public int refreshNow() {
        return refreshFor(clock.today());
    }

    /** 按指定业务日期立即刷新，绕过调度锁用于同步测试与运维补偿。 */
    public int refreshFor(LocalDate rankingDay) {
        int processed = scores.refreshAll(rankingDay);
        lastRefreshedDay.set(rankingDay);
        return processed;
    }

    private void runLockedRefresh(LocalDate rankingDay) {
        taskLock.tryRun(TASK_KEY, LOCK_TTL, () -> refreshFor(rankingDay));
    }
}
