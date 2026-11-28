package com.eypasoft.euframe.recommendation.engine.application;

import com.eypasoft.euframe.common.service.BusinessClock;
import com.eypasoft.euframe.recommendation.engine.application.port.in.HomeFeedMetricsQuery;
import com.eypasoft.euframe.recommendation.engine.application.port.out.HomeFeedStatPort;
import com.eypasoft.euframe.recommendation.engine.application.query.HomeFeedMetricsView;
import com.eypasoft.euframe.recommendation.engine.domain.RecallChannel;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** Queries recommendation statistics by business date and scope. */
@Service
public class HomeFeedMetricsService implements HomeFeedMetricsQuery {

    private final HomeFeedStatPort stats;
    private final BusinessClock clock;

    public HomeFeedMetricsService(HomeFeedStatPort stats, BusinessClock clock) {
        this.stats = stats;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public HomeFeedMetricsView recentMetrics(int days) {
        return recentMetrics(days, "ALL");
    }

    @Override
    @Transactional(readOnly = true)
    public HomeFeedMetricsView recentMetrics(int days, String scope) {
        if (!List.of("ALL", "LEGACY", "HOME", "VIDEO", "MUSIC", "GALLERY", "LITERATURE", "GAME").contains(scope)) {
            throw new com.eypasoft.euframe.common.exception.BusinessException(400, "推荐统计范围无效");
        }
        LocalDate to = clock.today();
        LocalDate from = to.minusDays(Math.max(1, Math.min(days, MAX_DAYS)) - 1L);
        List<HomeFeedStatPort.DailyStat> rows = stats.find(from, to, scope);

        Map<RecallChannel, Long> impressions = new EnumMap<>(RecallChannel.class);
        Map<RecallChannel, Long> clicks = new EnumMap<>(RecallChannel.class);
        rows.forEach(row -> {
            impressions.merge(row.reason(), row.impressions(), Long::sum);
            clicks.merge(row.reason(), row.clicks(), Long::sum);
        });
        List<HomeFeedMetricsView.ReasonTotal> totals = Arrays.stream(RecallChannel.values())
                .map(reason -> new HomeFeedMetricsView.ReasonTotal(reason.name(),
                        impressions.getOrDefault(reason, 0L), clicks.getOrDefault(reason, 0L)))
                .toList();
        List<HomeFeedMetricsView.DailyStat> daily = rows.stream()
                .map(row -> new HomeFeedMetricsView.DailyStat(row.day(), row.reason().name(), row.impressions(), row.clicks()))
                .toList();
        return new HomeFeedMetricsView(from, to, totals, daily);
    }

}
