package com.eypasoft.euframe.recommendation.engine.application;

import com.eypasoft.euframe.common.service.BusinessClock;
import com.eypasoft.euframe.recommendation.engine.application.port.in.HomeFeedMetricsQuery;
import com.eypasoft.euframe.recommendation.engine.application.port.out.HomeFeedStatPort;
import com.eypasoft.euframe.recommendation.engine.application.port.out.HomeFeedStatPort.DailyStat;
import com.eypasoft.euframe.recommendation.engine.application.port.out.RecommendationSessionStore;
import com.eypasoft.euframe.recommendation.engine.application.query.HomeFeedMetricsView;
import com.eypasoft.euframe.recommendation.engine.application.query.HomeFeedMetricsView.ReasonTotal;
import com.eypasoft.euframe.recommendation.engine.domain.RecallChannel;
import com.eypasoft.euframe.recommendation.engine.domain.RecommendationReason;
import com.eypasoft.euframe.recommendation.engine.domain.RecommendedArticle;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 线上指标：曝光按理由分组，点击只数第一次、且要给他看过；写不进去不影响主流程；后台看的窗口与合计。 */
class HomeFeedMetricsServiceTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 9, 25);

    private final HomeFeedStatPort stats = mock(HomeFeedStatPort.class);
    private final RecommendationSessionStore sessions = mock(RecommendationSessionStore.class);
    private final HomeFeedMetricsService metrics = new HomeFeedMetricsService(stats, sessions, new BusinessClock() {
        @Override public Instant now() { return Instant.parse("2026-09-25T04:00:00Z"); }
        @Override public LocalDate today() { return TODAY; }
        @Override public Instant startOfDay(LocalDate date) { return Instant.parse("2026-09-24T16:00:00Z"); }
    });

    @Test
    void impressionsAreGroupedByReason() {
        metrics.recordImpressions(List.of(recommended(1, RecallChannel.INTEREST), recommended(2, RecallChannel.INTEREST),
                recommended(3, RecallChannel.FRESH)));

        verify(stats).addImpressions(TODAY, Map.of(RecallChannel.INTEREST, 2, RecallChannel.FRESH, 1));
    }

    @Test
    void nothingShownForTheFirstTimeWritesNothing() {
        metrics.recordImpressions(List.of());

        verifyNoInteractions(stats);
    }

    @Test
    void onlyAFirstClickOnSomethingHeWasShownCounts() {
        when(sessions.markClicked(7, 1)).thenReturn(true);
        when(sessions.markClicked(7, 2)).thenReturn(false);

        metrics.recordClick(7, 1, RecallChannel.TITLE);
        metrics.recordClick(7, 2, RecallChannel.TITLE);

        verify(stats, times(1)).addClick(TODAY, RecallChannel.TITLE);
    }

    @Test
    void aDatabaseHiccupNeverFailsTheRecommendationOrTheClick() {
        doThrow(new DataAccessResourceFailureException("down")).when(stats).addImpressions(any(), any());
        doThrow(new DataAccessResourceFailureException("down")).when(stats).addClick(any(), any());
        when(sessions.markClicked(7, 1)).thenReturn(true);

        assertThatCode(() -> metrics.recordImpressions(List.of(recommended(1, RecallChannel.INTEREST))))
                .doesNotThrowAnyException();
        assertThatCode(() -> metrics.recordClick(7, 1, RecallChannel.INTEREST)).doesNotThrowAnyException();
    }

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

    private static RecommendedArticle recommended(long id, RecallChannel channel) {
        return new RecommendedArticle(id, new RecommendationReason(channel, null));
    }
}
