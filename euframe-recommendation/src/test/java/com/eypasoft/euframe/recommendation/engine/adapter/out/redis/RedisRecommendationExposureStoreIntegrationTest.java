package com.eypasoft.euframe.recommendation.engine.adapter.out.redis;

import com.eypasoft.euframe.content.application.query.ContentScope;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.recommendation.engine.domain.RecallChannel;
import com.eypasoft.euframe.testsupport.RedisIntegrationServer;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import java.time.LocalDate;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;

class RedisRecommendationExposureStoreIntegrationTest {
    @Test
    void deduplicatesBatchesAndAttributesClicksToTheFirstVisibleReasonWithinEachDayAndSection() {
        var configuration = new RedisStandaloneConfiguration(RedisIntegrationServer.host(), RedisIntegrationServer.port());
        var factory = new LettuceConnectionFactory(configuration);
        factory.afterPropertiesSet();
        try {
            var redis = new StringRedisTemplate(factory);
            var store = new RedisRecommendationExposureStore(redis);
            var scope = new ContentScope(ArticleType.GAME, null);
            var day = LocalDate.of(2026, 11, 19);
            var first = store.record(991, scope, day, Map.of(5L, RecallChannel.DISCOVERY, 6L, RecallChannel.INTEREST), false);
            assertThat(first.get(5L).firstImpression()).isTrue();
            assertThat(first.get(6L).firstClick()).isFalse();
            var clicked = store.record(991, scope, day, Map.of(5L, RecallChannel.TRENDING), true).get(5L);
            assertThat(clicked.reason()).isEqualTo(RecallChannel.DISCOVERY);
            assertThat(clicked.firstImpression()).isFalse();
            assertThat(clicked.firstClick()).isTrue();
            assertThat(store.record(991, scope, day, Map.of(5L, RecallChannel.TRENDING), true).get(5L).firstClick()).isFalse();
            assertThat(store.record(991, scope, day.plusDays(1), Map.of(5L, RecallChannel.TRENDING), false).get(5L).firstImpression()).isTrue();
            assertThat(store.record(991, ContentScope.ALL, day, Map.of(5L, RecallChannel.TRENDING), false).get(5L).firstImpression()).isTrue();
            assertThat(redis.getExpire("euframe:cache:v1:recommendation:visible:2026-11-19:GAME:991")).isBetween(172790L, 172800L);
        } finally { factory.destroy(); }
    }
}
