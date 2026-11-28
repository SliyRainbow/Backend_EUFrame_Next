package com.eypasoft.euframe.recommendation.engine.application;

import com.eypasoft.euframe.common.service.BusinessClock;
import com.eypasoft.euframe.recommendation.engine.application.port.in.HomeFeedMetricsQuery;
import com.eypasoft.euframe.recommendation.engine.application.port.out.HomeFeedStatPort;
import com.eypasoft.euframe.recommendation.engine.application.port.out.HomeFeedStatPort.DailyStat;
import com.eypasoft.euframe.recommendation.engine.application.query.HomeFeedMetricsView;
import com.eypasoft.euframe.recommendation.engine.application.query.HomeFeedMetricsView.ReasonTotal;
import com.eypasoft.euframe.recommendation.engine.domain.RecallChannel;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Verifies reporting windows and totals independently of exposure ingestion. */
class HomeFeedMetricsServiceTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 9, 25);

    private final HomeFeedStatPort stats = mock(HomeFeedStatPort.class);
    private final HomeFeedMetricsService metrics = new HomeFeedMetricsService(stats, new BusinessClock() {
        @Override public Instant now() { return Instant.parse("2026-09-25T04:00:00Z"); }
        @Override public LocalDate today() { return TODAY; }
        @Override public Instant startOfDay(LocalDate date) { return Instant.parse("2026-09-24T16:00:00Z"); }
    });

    @Test
    void theReportCoversTheRequestedDaysAndListsEveryReason() {
        when(stats.find(TODAY.minusDays(6), TODAY, "ALL")).thenReturn(List.of(
                new DailyStat(TODAY.minusDays(1), RecallChannel.SIMILAR, 40, 4),
                new DailyStat(TODAY, RecallChannel.SIMILAR, 10, 3),
                new DailyStat(TODAY, RecallChannel.TITLE, 5, 1)));

        HomeFeedMetricsView view = metrics.recentMetrics(7);

        assertThat(view.from()).isEqualTo(TODAY.minusDays(6));
        assertThat(view.to()).isEqualTo(TODAY);
        assertThat(view.totals()).extracting(ReasonTotal::reason)
                .containsExactly("INTEREST", "SIMILAR", "TITLE", "FOLLOWING", "TRENDING", "FRESH", "DISCOVERY");
        assertThat(view.totals()).contains(new ReasonTotal("SIMILAR", 50, 7), new ReasonTotal("TITLE", 5, 1),
                new ReasonTotal("FRESH", 0, 0));
        assertThat(view.days()).extracting(HomeFeedMetricsView.DailyStat::reason).containsExactly("SIMILAR", "SIMILAR", "TITLE");
    }

    @Test
    void theWindowStaysWithinWhatTheQueryAllows() {
        assertThat(metrics.recentMetrics(0).from()).isEqualTo(TODAY);
        assertThat(metrics.recentMetrics(10_000).from()).isEqualTo(TODAY.minusDays(HomeFeedMetricsQuery.MAX_DAYS - 1));
    }

}
