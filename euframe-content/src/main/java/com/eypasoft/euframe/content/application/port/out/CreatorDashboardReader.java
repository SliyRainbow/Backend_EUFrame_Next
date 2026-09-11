package com.eypasoft.euframe.content.application.port.out;

import com.eypasoft.euframe.content.application.port.in.GetCreatorDashboardUseCase.WorkSort;
import com.eypasoft.euframe.content.application.query.CreatorDashboardView;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.util.List;
import java.util.Map;

public interface CreatorDashboardReader {
    Map<ArticleStatus, Long> statusCounts(long ownerId);

    Map<ArticleType, Long> publishedByType(long ownerId);

    CreatorDashboardView.Totals totals(long ownerId);

    List<CreatorDashboardView.Item> pendingItems(long ownerId, int limit);

    List<CreatorDashboardView.Item> recentItems(long ownerId, int limit);

    List<CreatorDashboardView.Item> topItems(long ownerId, int limit);

    Page<CreatorDashboardView.Item> works(
            long ownerId,
            ArticleType type,
            ArticleStatus status,
            WorkSort sort,
            Pageable pageable
    );
}
