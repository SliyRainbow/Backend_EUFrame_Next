package com.eypasoft.euframe.common.utils;

import com.eypasoft.euframe.testsupport.RedisIntegrationServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class DistributedTaskLockIntegrationTest {
    private static final LettuceConnectionFactory CONNECTION_FACTORY = connectionFactory();
    private static final StringRedisTemplate REDIS = new StringRedisTemplate(CONNECTION_FACTORY);

    @BeforeEach
    void clearRedis() {
        REDIS.getConnectionFactory().getConnection().serverCommands().flushDb();
    }

    @AfterAll
    static void closeConnectionFactory() {
        CONNECTION_FACTORY.destroy();
    }

    @Test
    void onlyOneOwnerRunsAndReleaseAllowsTheNextOwner() {
        DistributedTaskLock lock = new DistributedTaskLock(REDIS);
        AtomicInteger runs = new AtomicInteger();

        assertThat(lock.tryRun("integration-task", Duration.ofMinutes(1), runs::incrementAndGet)).isTrue();
        assertThat(lock.tryRun("integration-task", Duration.ofMinutes(1), runs::incrementAndGet)).isTrue();
        assertThat(runs).hasValue(2);
    }

    @Test
    void aLeaseHeldByAnotherInstanceSkipsTheTask() {
        REDIS.opsForValue().set("euframe:task-lock:integration-task", "other", Duration.ofMinutes(1));
        AtomicInteger runs = new AtomicInteger();

        assertThat(new DistributedTaskLock(REDIS)
                .tryRun("integration-task", Duration.ofMinutes(1), runs::incrementAndGet)).isFalse();
        assertThat(runs).hasValue(0);
    }

    private static LettuceConnectionFactory connectionFactory() {
        RedisStandaloneConfiguration configuration = new RedisStandaloneConfiguration(
                RedisIntegrationServer.host(), RedisIntegrationServer.port());
        LettuceConnectionFactory factory = new LettuceConnectionFactory(configuration);
        factory.afterPropertiesSet();
        return factory;
    }
}
