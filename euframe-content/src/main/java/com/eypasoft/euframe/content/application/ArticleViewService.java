package com.eypasoft.euframe.content.application;

import com.eypasoft.euframe.common.service.BusinessClock;
import com.eypasoft.euframe.common.service.ScheduledTaskRunner;
import com.eypasoft.euframe.content.application.port.in.RecordArticleViewUseCase;
import com.eypasoft.euframe.content.application.port.out.ArticleViewPersistencePort;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * 文章浏览计数。去重与自增由 {@link ArticleViewPersistencePort} 的单条 CTE 原子完成，
 * 这里只负责参数校验与调度；调用方（web 层）保证只在详情成功可见时触发。
 *
 * <p>「今天」一律取自 {@link BusinessClock}（业务时区，缺省 Asia/Shanghai），
 * 不用 {@code LocalDate.now()}：后者跟随 JVM 默认时区，部署到 UTC 机器时日界线会
 * 错位 8 小时，与成长模块的口径也不一致。</p>
 */
@Service
public class ArticleViewService implements RecordArticleViewUseCase {

    private final ArticleViewPersistencePort views;
    private final BusinessClock clock;
    private final ScheduledTaskRunner taskLock;

    public ArticleViewService(ArticleViewPersistencePort views, BusinessClock clock, ScheduledTaskRunner taskLock) {
        this.views = views;
        this.clock = clock;
        this.taskLock = taskLock;
    }

    @Override
    public void recordView(long articleId, String viewKey) {
        if (articleId <= 0 || viewKey == null || viewKey.isBlank()) return;
        views.recordViewIfNew(articleId, viewKey, clock.today());
    }

    /**
     * 浏览去重标记只保留近两天，凌晨清理（与论坛的 04:40 错开）。
     *
     * <p>cutoff 必须与写入时用的是同一套日历口径，否则可能删掉业务上仍算「今天」的标记。
     * 注意 cron 表达式本身仍按 JVM 时区触发；真正决定删哪些数据的是这里的 cutoff。</p>
     */
    @Scheduled(fixedDelayString = "${app.content.view-dedup-cleanup-delay-ms:60000}")
    public void purgeStaleViewMarks() {
        taskLock.tryRun("content:view-dedup-cleanup", java.time.Duration.ofMinutes(10),
                () -> {
                    views.purgeViewMarksBefore(clock.today().minusDays(1));
                    views.purgeDailyViewsBefore(clock.today().minusDays(90));
                });
    }
}
