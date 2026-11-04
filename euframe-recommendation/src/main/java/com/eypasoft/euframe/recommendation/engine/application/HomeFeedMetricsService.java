package com.eypasoft.euframe.recommendation.engine.application;

import com.eypasoft.euframe.common.service.BusinessClock;
import com.eypasoft.euframe.recommendation.engine.application.port.in.HomeFeedMetricsQuery;
import com.eypasoft.euframe.recommendation.engine.application.port.in.RecordHomeFeedClickUseCase;
import com.eypasoft.euframe.recommendation.engine.application.port.out.HomeFeedStatPort;
import com.eypasoft.euframe.recommendation.engine.application.port.out.RecommendationSessionStore;
import com.eypasoft.euframe.recommendation.engine.application.query.HomeFeedMetricsView;
import com.eypasoft.euframe.recommendation.engine.domain.RecallChannel;
import com.eypasoft.euframe.recommendation.engine.domain.RecommendedArticle;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 首页个性化推荐的线上指标：按天（业务时区）、按推荐理由数曝光与点击，后台看各路召回的点击率，
 * 给排序权重做线上校准。曝光、点击都按人去重（近 3 天同一人同一部只算一次，去重记录见曝光存储），
 * 点击率 = 点击 / 曝光才是一个比例。
 *
 * <p>尽力而为：计数写不进去只记告警，不影响出推荐，也不让点击请求失败。</p>
 */
@Service
public class HomeFeedMetricsService implements RecordHomeFeedClickUseCase, HomeFeedMetricsQuery {
    private static final Logger log = LoggerFactory.getLogger(HomeFeedMetricsService.class);

    private final HomeFeedStatPort stats;
    private final RecommendationSessionStore sessions;
    private final BusinessClock clock;

    public HomeFeedMetricsService(HomeFeedStatPort stats, RecommendationSessionStore sessions, BusinessClock clock) {
        this.stats = stats;
        this.sessions = sessions;
        this.clock = clock;
    }

    /** @param firstShown 近几天里第一次给他看的那些：按理由各记一次曝光 */
    public void recordImpressions(Collection<RecommendedArticle> firstShown) {
        if (firstShown.isEmpty()) return;
        Map<RecallChannel, Integer> counts = new EnumMap<>(RecallChannel.class);
        firstShown.forEach(article -> counts.merge(article.reason().channel(), 1, Integer::sum));
        try {
            stats.addImpressions(clock.today(), counts);
        } catch (DataAccessException exception) {
            warn("impressions", exception);
        }
    }

    @Override
    public void recordClick(long userId, long articleId, RecallChannel reason) {
        if (!sessions.markClicked(userId, articleId)) return;
        try {
            stats.addClick(clock.today(), reason);
        } catch (DataAccessException exception) {
            warn("click", exception);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public HomeFeedMetricsView recentMetrics(int days) {
        LocalDate to = clock.today();
        LocalDate from = to.minusDays(Math.max(1, Math.min(days, MAX_DAYS)) - 1L);
        List<HomeFeedStatPort.DailyStat> rows = stats.find(from, to);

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

    private static void warn(String metric, DataAccessException exception) {
        log.warn("Recording home feed {} failed, skipping: {}", metric, exception.getMessage());
    }
}
