package com.eypasoft.euframe.content.application;

import com.eypasoft.euframe.content.application.port.in.RecordArticleViewUseCase;
import com.eypasoft.euframe.content.application.port.out.ArticleViewPersistencePort;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDate;

/**
 * 文章浏览计数。去重与自增由 {@link ArticleViewPersistencePort} 的单条 CTE 原子完成，
 * 这里只负责参数校验与调度；调用方（web 层）保证只在详情成功可见时触发。
 */
@Service
public class ArticleViewService implements RecordArticleViewUseCase {

    private final ArticleViewPersistencePort views;

    public ArticleViewService(ArticleViewPersistencePort views) {
        this.views = views;
    }

    @Override
    public void recordView(long articleId, String viewKey) {
        if (articleId <= 0 || viewKey == null || viewKey.isBlank()) return;
        views.recordViewIfNew(articleId, viewKey, LocalDate.now());
    }

    /** 浏览去重标记只保留近两天，凌晨清理（与论坛的 04:40 错开）。 */
    @Scheduled(cron = "${app.content.view-dedup-cleanup-cron:0 55 4 * * *}")
    public void purgeStaleViewMarks() {
        views.purgeViewMarksBefore(LocalDate.now().minusDays(1));
    }
}
