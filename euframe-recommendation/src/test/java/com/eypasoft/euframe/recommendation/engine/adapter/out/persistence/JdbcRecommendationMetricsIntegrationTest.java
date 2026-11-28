package com.eypasoft.euframe.recommendation.engine.adapter.out.persistence;

import com.eypasoft.euframe.recommendation.engine.domain.RecallChannel;
import com.eypasoft.euframe.testsupport.PostgresIntegrationDatabase;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import java.time.LocalDate;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;

class JdbcRecommendationMetricsIntegrationTest {
    @Test
    void keepsLegacyAndSectionMetricsSeparate() {
        var jdbc = new NamedParameterJdbcTemplate(PostgresIntegrationDatabase.dataSource());
        var stats = new JdbcHomeFeedStatAdapter(jdbc);
        var day = LocalDate.of(2090, 1, 1);
        try {
            jdbc.update("INSERT INTO recommendation.home_feed_daily_stat(stat_date,scope_type,reason,impressions,clicks) "
                    + "VALUES (:day,'LEGACY','TRENDING',50,0)", Map.of("day", day));
            stats.addObserved(day, "GAME", Map.of(RecallChannel.DISCOVERY, 3), Map.of(RecallChannel.DISCOVERY, 1));
            stats.addObserved(day, "HOME", Map.of(RecallChannel.DISCOVERY, 2), Map.of());
            assertThat(stats.find(day, day, "ALL")).singleElement().satisfies(row -> {
                assertThat(row.impressions()).isEqualTo(5);
                assertThat(row.clicks()).isEqualTo(1);
            });
            assertThat(stats.find(day, day, "GAME")).singleElement().satisfies(row -> assertThat(row.impressions()).isEqualTo(3));
            assertThat(stats.find(day, day, "LEGACY")).singleElement().satisfies(row -> assertThat(row.impressions()).isEqualTo(50));
            assertThat(stats.find(day, day, "MUSIC")).isEmpty();
        } finally { jdbc.update("DELETE FROM recommendation.home_feed_daily_stat WHERE stat_date=:day", Map.of("day", day)); }
    }
}
