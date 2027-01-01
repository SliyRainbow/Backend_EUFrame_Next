package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.common.model.PageWindow;

import com.eypasoft.euframe.common.model.PageSizePolicy;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.content.application.port.in.GetCreatorDashboardUseCase;
import com.eypasoft.euframe.content.application.port.out.CreatorDashboardReader;
import com.eypasoft.euframe.content.api.model.ArticleStatus;
import com.eypasoft.euframe.content.api.model.ArticleType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

@Service
public class CreatorDashboardQueryService implements GetCreatorDashboardUseCase {

    private final CreatorDashboardReader reader;

    public CreatorDashboardQueryService(CreatorDashboardReader reader) {
        this.reader = reader;
    }

    @Override
    @Transactional(readOnly = true)
    public CreatorDashboardView.Dashboard dashboard(long ownerId) {
        CreatorDashboardReader.DashboardSummary summary = reader.summary(ownerId);
        CreatorDashboardReader.DashboardItems items = reader.dashboardItems(ownerId, 6, 6, 5);
        return new CreatorDashboardView.Dashboard(
                completeStatusCounts(summary.statusCounts()),
                completeTypeCounts(summary.publishedByType()),
                summary.totals(),
                items.pendingItems(),
                items.recentItems(),
                items.topItems(),
                Instant.now()
        );
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<CreatorDashboardView.Item> works(
            long ownerId,
            ArticleType type,
            ArticleStatus status,
            String keyword,
            WorkSort sort,
            int page,
            int size
    ) {
        int pageIndex = Math.max(0, page - 1);
        int pageSize = PageSizePolicy.BACKOFFICE.resolve(size);
        PageResult<CreatorDashboardView.Item> result = reader.works(
                ownerId, type, status, keyword, sort == null ? WorkSort.UPDATED : sort,
                new PageWindow(pageIndex, pageSize));
        return result;
    }

    private static Map<String, Long> completeStatusCounts(Map<ArticleStatus, Long> counts) {
        Map<String, Long> result = new LinkedHashMap<>();
        for (ArticleStatus status : ArticleStatus.values()) {
            result.put(status.name(), counts.getOrDefault(status, 0L));
        }
        return result;
    }

    private static Map<String, Long> completeTypeCounts(Map<ArticleType, Long> counts) {
        Map<String, Long> result = new LinkedHashMap<>();
        for (ArticleType type : ArticleType.values()) {
            result.put(type.name(), counts.getOrDefault(type, 0L));
        }
        return result;
    }
}
