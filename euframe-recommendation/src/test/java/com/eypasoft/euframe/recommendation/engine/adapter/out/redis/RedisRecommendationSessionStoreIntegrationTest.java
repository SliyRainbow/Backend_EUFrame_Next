package com.eypasoft.euframe.recommendation.engine.adapter.out.redis;

import com.eypasoft.euframe.common.service.BusinessClock;
import com.eypasoft.euframe.content.domain.model.ContentRating;
import com.eypasoft.euframe.content.domain.model.ArticleType;
import com.eypasoft.euframe.content.application.query.ContentScope;
import com.eypasoft.euframe.recommendation.engine.domain.RecallChannel;
import com.eypasoft.euframe.recommendation.engine.domain.RecommendationReason;
import com.eypasoft.euframe.recommendation.engine.domain.RecommendationSession;
import com.eypasoft.euframe.recommendation.engine.domain.RecommendedArticle;
import com.eypasoft.euframe.testsupport.RedisIntegrationServer;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;

/** 在真 Redis 上验证会话读写与 TTL、曝光窗口与上限、首次曝光与点击的去重、输入变了删会话，以及运维手册里写的最小 ACL 够用。 */
class RedisRecommendationSessionStoreIntegrationTest {
    private static final LettuceConnectionFactory CONNECTION_FACTORY = connectionFactory(null, null);
    private static final StringRedisTemplate REDIS = new StringRedisTemplate(CONNECTION_FACTORY);
    private static final Instant T0 = Instant.parse("2026-09-25T00:00:00Z");

    private final MutableClock clock = new MutableClock();
    private final RedisRecommendationSessionStore store = new RedisRecommendationSessionStore(REDIS, new ObjectMapper(), clock);

    @BeforeEach
    void clearRedis() {
        try (var connection = CONNECTION_FACTORY.getConnection()) {
            connection.serverCommands().flushDb();
        }
        clock.now = T0;
    }

    @AfterAll
    static void closeConnectionFactory() {
        CONNECTION_FACTORY.destroy();
    }

    @Test
    void aSessionRoundTripsAndExpiresOnItsOwn() {
        RecommendationSession session = new RecommendationSession(42, ContentRating.TEEN, List.of(
                new RecommendedArticle(3, new RecommendationReason(RecallChannel.SIMILAR, 11L)),
                new RecommendedArticle(1, new RecommendationReason(RecallChannel.INTEREST, 12L)),
                new RecommendedArticle(2, new RecommendationReason(RecallChannel.TRENDING, null))));

        store.save(7, session);

        assertThat(store.find(7)).contains(session);
        assertThat(store.find(8)).isEmpty();
        assertThat(REDIS.getExpire(RedisRecommendationSessionStore.SESSION_KEY + 7))
                .isBetween(RedisRecommendationSessionStore.SESSION_TTL.toSeconds() - 5, RedisRecommendationSessionStore.SESSION_TTL.toSeconds());
    }

    @Test
    void scopesCoexistExpireIndependentlyAndAreEvictedTogether() {
        ContentScope scope = new ContentScope(ArticleType.VIDEO, "animations");
        RecommendationSession video = new RecommendationSession(8, ContentRating.GENERAL, session(8, 4L).articles(), scope);
        store.save(7, session(7, 1L));
        clock.now = T0.plus(Duration.ofMinutes(20));
        store.save(7, video);
        assertThat(store.find(7)).isPresent();
        assertThat(store.find(7, scope)).contains(video);

        clock.now = T0.plus(Duration.ofMinutes(31));
        assertThat(store.find(7)).isEmpty();
        assertThat(store.find(7, scope)).contains(video);
        store.save(7, session(9, 2L));
        store.evict(7);
        assertThat(store.find(7)).isEmpty();
        assertThat(store.find(7, scope)).isEmpty();
    }

    @Test
    void arbitraryScopesCannotGrowTheCacheWithoutBoundOrEvictExistingSessions() {
        store.save(7, session(7, 1L));
        for (int index = 0; index < 100; index++) {
            ContentScope scope = new ContentScope(ArticleType.VIDEO, "category-" + index);
            store.save(7, new RecommendationSession(8, ContentRating.GENERAL, List.of(), scope));
        }
        assertThat(REDIS.opsForHash().size(RedisRecommendationSessionStore.SESSION_KEY + 7))
                .isEqualTo(RedisRecommendationSessionStore.MAX_SCOPES);
        assertThat(store.find(7)).contains(session(7, 1L));
    }

    @Test
    void aSessionThatCannotBeReadIsTreatedAsMissing() {
        REDIS.opsForHash().put(RedisRecommendationSessionStore.SESSION_KEY + 7, ContentScope.ALL.key(), "not|a-session");
        REDIS.opsForHash().put(RedisRecommendationSessionStore.SESSION_KEY + 8, ContentScope.ALL.key(), "42|TEEN|3,1,2");

        assertThat(store.find(7)).isEmpty();
        // 改版前写的纯文本会话：读不出理由，当作没有、重排一份
        assertThat(store.find(8)).isEmpty();
    }

    @Test
    void exposureOnlyRemembersTheLastThreeDays() {
        store.markExposed(7, List.of(1L, 2L, 3L));
        clock.now = T0.plus(Duration.ofDays(2));
        store.markExposed(7, List.of(4L));

        assertThat(store.recentlyExposed(7)).containsExactlyInAnyOrder(1L, 2L, 3L, 4L);

        // 过了窗口：读的时候不算，下一次写的时候顺手删掉
        clock.now = T0.plus(Duration.ofDays(3)).plusSeconds(60);
        assertThat(store.recentlyExposed(7)).containsExactly(4L);
        store.markExposed(7, List.of(5L));
        assertThat(REDIS.opsForZSet().zCard(RedisRecommendationSessionStore.EXPOSURE_KEY + 7)).isEqualTo(2);
        assertThat(REDIS.getExpire(RedisRecommendationSessionStore.EXPOSURE_KEY + 7))
                .isGreaterThan(RedisRecommendationSessionStore.EXPOSURE_WINDOW.toSeconds() - 5);
    }

    @Test
    void markingExposureTellsWhichWorksAreShownForTheFirstTime() {
        assertThat(store.markExposed(7, List.of(1L, 2L))).containsExactlyInAnyOrder(1L, 2L);
        clock.now = T0.plusSeconds(60);

        // 2 号刚给他看过：时刻刷新（降权从现在算），但不是第一次
        assertThat(store.markExposed(7, List.of(2L, 3L))).containsExactly(3L);
        assertThat(REDIS.opsForZSet().score(RedisRecommendationSessionStore.EXPOSURE_KEY + 7, "2"))
                .isEqualTo((double) T0.plusSeconds(60).toEpochMilli());
    }

    @Test
    void aClickCountsOnceAndOnlyForSomethingThatWasShown() {
        assertThat(store.markClicked(7, 5)).as("没给他看过").isFalse();
        store.markExposed(7, List.of(5L));

        assertThat(store.markClicked(7, 5)).isTrue();
        clock.now = T0.plusSeconds(60);
        assertThat(store.markClicked(7, 5)).as("已经点过").isFalse();
        assertThat(REDIS.opsForZSet().score(RedisRecommendationSessionStore.CLICK_KEY + 7, "5"))
                .as("去重窗口从第一次点开算").isEqualTo((double) T0.toEpochMilli());
        assertThat(REDIS.getExpire(RedisRecommendationSessionStore.CLICK_KEY + 7))
                .isGreaterThan(RedisRecommendationSessionStore.EXPOSURE_WINDOW.toSeconds() - 5);

        // 曝光过了窗口：再点也不算（点的是很久以前刷到的）
        clock.now = T0.plus(Duration.ofDays(3)).plusSeconds(120);
        assertThat(store.markClicked(7, 5)).isFalse();
    }

    @Test
    void exposureKeepsOnlyTheMostRecentEntriesWhenSomeoneScrollsForever() {
        store.markExposed(7, LongStream.rangeClosed(1, RedisRecommendationSessionStore.MAX_EXPOSED).boxed().toList());
        clock.now = T0.plusSeconds(1);
        store.markExposed(7, List.of(5_001L, 5_002L));

        assertThat(REDIS.opsForZSet().zCard(RedisRecommendationSessionStore.EXPOSURE_KEY + 7))
                .isEqualTo(RedisRecommendationSessionStore.MAX_EXPOSED);
        assertThat(store.recentlyExposed(7)).contains(5_001L, 5_002L);
    }

    @Test
    void evictingOutsideATransactionDropsTheSessionButKeepsTheExposure() {
        store.save(7, session(1, 1L));
        store.save(8, session(2, 2L));
        store.markExposed(7, List.of(1L));

        store.evict(7);

        assertThat(store.find(7)).isEmpty();
        assertThat(store.find(8)).isPresent();
        assertThat(store.recentlyExposed(7)).containsExactly(1L);
    }

    @Test
    void evictingInsideATransactionWaitsForTheCommitAndSkipsARollback() {
        RecommendationSession session = session(1, 1L);
        store.save(7, session);

        inTransaction(TransactionSynchronization.STATUS_ROLLED_BACK, () -> store.evict(7));
        assertThat(store.find(7)).contains(session);

        inTransaction(TransactionSynchronization.STATUS_COMMITTED, () -> {
            store.evict(7);
            // 提交前另一个请求读到的仍是旧会话：新输入还没对别人可见
            assertThat(store.find(7)).contains(session);
        });
        assertThat(store.find(7)).isEmpty();
    }

    @Test
    void worksUnderTheMinimalAclFromTheRunbook() {
        try (var connection = CONNECTION_FACTORY.getConnection()) {
            String[] arguments = {"SETUSER", "recommendation_test", "on", ">temporary-test-secret", "~euframe:cache:v1:*",
                    "+@connection", "+get", "+set", "+zadd", "+zscore", "+zrangebyscore", "+zremrangebyscore",
                    "+zremrangebyrank", "+expire", "+del", "+hget", "+hset", "+hexists", "+hlen", "+eval", "+evalsha"};
            connection.execute("ACL", Arrays.stream(arguments)
                    .map(value -> value.getBytes(StandardCharsets.UTF_8)).toArray(byte[][]::new));
        }
        LettuceConnectionFactory restricted = connectionFactory("recommendation_test", "temporary-test-secret");
        try {
            var restrictedStore = new RedisRecommendationSessionStore(new StringRedisTemplate(restricted),
                    new ObjectMapper(), clock);
            RecommendationSession session = session(5, 9L);

            restrictedStore.save(7, session);
            assertThat(restrictedStore.markExposed(7, List.of(9L))).containsExactly(9L);

            assertThat(restrictedStore.find(7)).contains(session);
            assertThat(restrictedStore.recentlyExposed(7)).containsExactly(9L);
            assertThat(restrictedStore.markClicked(7, 9)).isTrue();
            restrictedStore.evict(7);
            assertThat(restrictedStore.find(7)).isEmpty();
        } finally {
            restricted.destroy();
        }
    }

    private static RecommendationSession session(long seed, Long... articleIds) {
        return new RecommendationSession(seed, ContentRating.GENERAL, Arrays.stream(articleIds)
                .map(id -> new RecommendedArticle(id, new RecommendationReason(RecallChannel.INTEREST, null)))
                .collect(Collectors.toList()), ContentScope.ALL, new java.util.UUID(0, seed).toString());
    }

    /** 模拟事务同步的生命周期：跑完 body 再按结局回调，与 Spring 事务管理器提交/回滚时的顺序一致。 */
    private static void inTransaction(int outcome, Runnable body) {
        TransactionSynchronizationManager.initSynchronization();
        try {
            body.run();
            List<TransactionSynchronization> synchronizations = TransactionSynchronizationManager.getSynchronizations();
            if (outcome == TransactionSynchronization.STATUS_COMMITTED) {
                synchronizations.forEach(TransactionSynchronization::afterCommit);
            }
            synchronizations.forEach(synchronization -> synchronization.afterCompletion(outcome));
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private static LettuceConnectionFactory connectionFactory(String username, String password) {
        RedisStandaloneConfiguration configuration = new RedisStandaloneConfiguration(
                RedisIntegrationServer.host(), RedisIntegrationServer.port());
        if (username != null) {
            configuration.setUsername(username);
            configuration.setPassword(password);
        }
        LettuceConnectionFactory factory = new LettuceConnectionFactory(configuration);
        factory.afterPropertiesSet();
        return factory;
    }

    private static final class MutableClock implements BusinessClock {
        Instant now = T0;

        @Override public Instant now() { return now; }
        @Override public LocalDate today() { return LocalDate.of(2026, 9, 25); }
        @Override public Instant startOfDay(LocalDate date) { return T0; }
    }
}
