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
    Map<ArticleStatus, Long> statusCounts(long ownerId);

    Map<ArticleType, Long> publishedByType(long ownerId);

    CreatorDashboardView.Totals totals(long ownerId);

    List<CreatorDashboardView.Item> pendingItems(long ownerId, int limit);

    List<CreatorDashboardView.Item> recentItems(long ownerId, int limit);

    List<CreatorDashboardView.Item> topItems(long ownerId, int limit);

    default PageResult<CreatorDashboardView.Item> works(
            long ownerId,
            ArticleType type,
            ArticleStatus status,
            WorkSort sort,
            PageWindow pageable
    ) {
        return works(ownerId, type, status, null, sort, pageable);
    }

    PageResult<CreatorDashboardView.Item> works(
            long ownerId,
            ArticleType type,
            ArticleStatus status,
            String keyword,
            WorkSort sort,
            PageWindow pageable
    );
}
