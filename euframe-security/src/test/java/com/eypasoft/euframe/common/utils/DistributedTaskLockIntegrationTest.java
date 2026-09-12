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
        REDIS.opsForValue().set(DistributedTaskLock.KEY_PREFIX + "integration-task", "other", Duration.ofMinutes(1));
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

    @Test
    void lockWorksWithTheSameKeyRestrictionAsTheApplicationAcl() {
        try (var connection = REDIS.getConnectionFactory().getConnection()) {
            String[] arguments = {"SETUSER", "task_test", "on", ">temporary-test-secret", "~euframe:cache:v1:*",
                    "+@connection", "+get", "+set", "+del", "+eval", "+evalsha", "+script"};
            byte[][] bytes = java.util.Arrays.stream(arguments)
                    .map(value -> value.getBytes(java.nio.charset.StandardCharsets.UTF_8)).toArray(byte[][]::new);
            connection.execute("ACL", bytes);
        }
        RedisStandaloneConfiguration configuration = new RedisStandaloneConfiguration(
                RedisIntegrationServer.host(), RedisIntegrationServer.port());
        configuration.setUsername("task_test");
        configuration.setPassword("temporary-test-secret");
        LettuceConnectionFactory factory = new LettuceConnectionFactory(configuration);
        factory.afterPropertiesSet();
        try {
            AtomicInteger runs = new AtomicInteger();
            var restricted = new DistributedTaskLock(new StringRedisTemplate(factory));
            assertThat(restricted.tryRun("acl-test", Duration.ofMinutes(1), runs::incrementAndGet)).isTrue();
            assertThat(restricted.tryRun("acl-test", Duration.ofMinutes(1), runs::incrementAndGet)).isTrue();
            assertThat(runs).hasValue(2);
        } finally { factory.destroy(); }
    }

    @Test
    void oldOwnerDoesNotDeleteAReplacementLease() {
        DistributedTaskLock lock = new DistributedTaskLock(REDIS);
        lock.tryRun("replacement-test", Duration.ofMinutes(1), () ->
                REDIS.opsForValue().set(DistributedTaskLock.KEY_PREFIX + "replacement-test", "replacement", Duration.ofMinutes(1)));
        assertThat(REDIS.opsForValue().get(DistributedTaskLock.KEY_PREFIX + "replacement-test")).isEqualTo("replacement");
    }
}
