package com.eypasoft.euframe.recommendation.engine.adapter.out.redis;

import com.eypasoft.euframe.common.service.BusinessClock;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.recommendation.engine.domain.RecallChannel;
import com.eypasoft.euframe.recommendation.engine.domain.RecommendationReason;
import com.eypasoft.euframe.recommendation.engine.domain.RecommendationSession;
import com.eypasoft.euframe.recommendation.engine.domain.RecommendedArticle;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Redis 挂了：会话、曝光、点击都按「没有」处理，推荐照样能排、首页不报错（与全站缓存同一取向）；会话值只认自己写的。 */
class RedisRecommendationSessionStoreTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final RecommendationSession SESSION = new RecommendationSession(42, ContentRating.TEEN, List.of(
            new RecommendedArticle(3, new RecommendationReason(RecallChannel.SIMILAR, 9L)),
            new RecommendedArticle(1, new RecommendationReason(RecallChannel.FOLLOWING, null))));

    @Test
    void anUnavailableRedisDegradesToMissesInsteadOfFailingTheRequest() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        RedisConnectionFailureException down = new RedisConnectionFailureException("connection refused");
        when(redis.opsForHash()).thenThrow(down);
        when(redis.opsForZSet()).thenThrow(down);
        when(redis.executePipelined(any(RedisCallback.class))).thenThrow(down);
        RedisRecommendationSessionStore store = new RedisRecommendationSessionStore(redis, JSON, clock());

        assertThat(store.find(7)).isEmpty();
        assertThat(store.recentlyExposed(7)).isEmpty();
        assertThatCode(() -> store.save(7, SESSION)).doesNotThrowAnyException();
        assertThat(store.markExposed(7, List.of(1L))).isEmpty();
        assertThat(store.markClicked(7, 1)).isFalse();
    }

    @Test
    void readsBackOnlyWhatItWrote() throws JsonProcessingException {
        RedisRecommendationSessionStore store = new RedisRecommendationSessionStore(mock(StringRedisTemplate.class), JSON, clock());

        assertThat(store.parse(JSON.writeValueAsString(RedisRecommendationSessionStore.StoredSession.of(
                SESSION, clock().now().plusSeconds(1800).toEpochMilli()))))
                .contains(SESSION);
        // 改版前的纯文本会话、坏值、认不出的理由、缺了理由：都当作没有，重排一份
        assertThat(store.parse("42|TEEN|3,1,2")).isEmpty();
        assertThat(store.parse("{")).isEmpty();
        assertThat(store.parse("{\"seed\":42,\"rating\":\"TEEN\",\"articles\":[{\"id\":3,\"channel\":\"GONE\"}]}")).isEmpty();
        assertThat(store.parse("{\"seed\":42,\"rating\":\"TEEN\",\"articles\":[{\"id\":3}]}")).isEmpty();
        assertThat(store.parse("{\"seed\":42,\"articles\":[]}")).isEmpty();
    }

    private static BusinessClock clock() {
        Instant now = Instant.parse("2026-09-25T00:00:00Z");
        return new BusinessClock() {
            @Override public Instant now() { return now; }
            @Override public LocalDate today() { return LocalDate.of(2026, 9, 25); }
            @Override public Instant startOfDay(LocalDate date) { return now; }
        };
    }
}
