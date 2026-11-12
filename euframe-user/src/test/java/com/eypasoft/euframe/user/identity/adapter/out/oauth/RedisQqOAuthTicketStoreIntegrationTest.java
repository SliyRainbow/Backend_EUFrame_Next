package com.eypasoft.euframe.user.identity.adapter.out.oauth;

import com.eypasoft.euframe.testsupport.RedisIntegrationServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class RedisQqOAuthTicketStoreIntegrationTest {
    private static final LettuceConnectionFactory CONNECTION = connection();
    private static final StringRedisTemplate REDIS = new StringRedisTemplate(CONNECTION);
    private final RedisQqOAuthTicketStore store = new RedisQqOAuthTicketStore(REDIS);
    private final String key = "test:qq-ticket:" + UUID.randomUUID();

    @AfterEach void cleanup() { REDIS.delete(key); }
    @AfterAll static void close() { CONNECTION.destroy(); }

    @Test
    void foreignBrowsersCannotConsumeTheOwnersTicketAndExpiryRemovesIt() {
        store.save(key, "owner:user:version", Duration.ofMinutes(1));
        assertThat(REDIS.getExpire(key)).isBetween(1L, 60L);
        assertThat(store.consumeBound(key, "foreign")).isEmpty();
        assertThat(store.consumeBound(key, "owner")).contains("user:version");
        assertThat(store.consumeBound(key, "owner")).isEmpty();
        store.save(key, "return-path", Duration.ofMinutes(1));
        REDIS.expire(key, Duration.ZERO);
        assertThat(store.consume(key)).isEmpty();
    }

    @Test
    void concurrentExchangesHaveExactlyOneWinner() throws Exception {
        store.save(key, "owner:identity", Duration.ofMinutes(1));
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> {
                start.await();
                return store.consumeBound(key, "owner");
            });
            var second = executor.submit(() -> {
                start.await();
                return store.consumeBound(key, "owner");
            });
            start.countDown();
            int winners = (first.get(5, TimeUnit.SECONDS).isPresent() ? 1 : 0)
                    + (second.get(5, TimeUnit.SECONDS).isPresent() ? 1 : 0);
            assertThat(winners).isEqualTo(1);
        }
    }

    private static LettuceConnectionFactory connection() {
        var factory = new LettuceConnectionFactory(RedisIntegrationServer.host(), RedisIntegrationServer.port());
        factory.afterPropertiesSet();
        return factory;
    }
}
