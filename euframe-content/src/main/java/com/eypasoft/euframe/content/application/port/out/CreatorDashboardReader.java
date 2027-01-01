package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.common.model.PageWindow;

import com.eypasoft.euframe.common.model.PageResult;

import com.eypasoft.euframe.content.application.port.in.GetCreatorDashboardUseCase.WorkSort;
import com.eypasoft.euframe.content.application.query.CreatorDashboardView;
import com.eypasoft.euframe.content.api.model.ArticleStatus;
import com.eypasoft.euframe.content.api.model.ArticleType;

import java.util.List;
import java.util.Map;

public interface CreatorDashboardReader {
    DashboardSummary summary(long ownerId);

    DashboardItems dashboardItems(long ownerId, int pendingLimit, int recentLimit, int topLimit);

    PageResult<CreatorDashboardView.Item> works(
            long ownerId,
            ArticleType type,
            ArticleStatus status,
            String keyword,
            WorkSort sort,
            PageWindow pageable
    );

    record DashboardSummary(
            Map<ArticleStatus, Long> statusCounts,
            Map<ArticleType, Long> publishedByType,
            CreatorDashboardView.Totals totals
    ) { }

    record DashboardItems(
            List<CreatorDashboardView.Item> pendingItems,
            List<CreatorDashboardView.Item> recentItems,
            List<CreatorDashboardView.Item> topItems
    ) { }
}
