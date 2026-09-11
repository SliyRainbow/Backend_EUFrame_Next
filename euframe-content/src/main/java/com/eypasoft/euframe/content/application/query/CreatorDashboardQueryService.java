package com.eypasoft.euframe.content.application.query;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.content.application.port.in.GetCreatorDashboardUseCase;
import com.eypasoft.euframe.content.application.port.out.CreatorDashboardReader;
import com.eypasoft.euframe.content.domain.model.ArticleStatus;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

@Service
public class CreatorDashboardQueryService implements GetCreatorDashboardUseCase {
    private static final int DEFAULT_SIZE = 20;
    private static final int MAX_SIZE = 100;

    private final CreatorDashboardReader reader;

    public CreatorDashboardQueryService(CreatorDashboardReader reader) {
        this.reader = reader;
    }

    @Override
    @Transactional(readOnly = true)
    public CreatorDashboardView.Dashboard dashboard(long ownerId) {
        return new CreatorDashboardView.Dashboard(
                completeStatusCounts(reader.statusCounts(ownerId)),
                completeTypeCounts(reader.publishedByType(ownerId)),
                reader.totals(ownerId),
                reader.pendingItems(ownerId, 6),
                reader.recentItems(ownerId, 6),
                reader.topItems(ownerId, 5),
                Instant.now()
        );
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<CreatorDashboardView.Item> works(
            long ownerId,
            ArticleType type,
            ArticleStatus status,
            WorkSort sort,
            int page,
            int size
    ) {
        int pageIndex = Math.max(0, page - 1);
        int pageSize = size < 1 ? DEFAULT_SIZE : Math.min(size, MAX_SIZE);
        Page<CreatorDashboardView.Item> result = reader.works(
                ownerId, type, status, sort == null ? WorkSort.UPDATED : sort,
                PageRequest.of(pageIndex, pageSize));
        return new PageResult<>(result.getContent(), result.getTotalElements(), result.getTotalPages(),
                result.getNumber(), result.getSize(), result.isFirst(), result.isLast(), result.isEmpty(),
                result.getNumberOfElements());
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
