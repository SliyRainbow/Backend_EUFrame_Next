package com.eypasoft.euframe.common.utils;

import com.eypasoft.euframe.testsupport.RedisIntegrationServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class RedisSecurityInfrastructureIntegrationTest {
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
    void fixedWindowLimitIsAtomicAndExpires() {
        RateLimiter limiter = new RateLimiter(REDIS);

        assertThat(limiter.tryAcquire("integration:login:127.0.0.1", 3, 60)).isTrue();
        assertThat(limiter.tryAcquire("integration:login:127.0.0.1", 3, 60)).isTrue();
        assertThat(limiter.tryAcquire("integration:login:127.0.0.1", 3, 60)).isTrue();
        assertThat(limiter.tryAcquire("integration:login:127.0.0.1", 3, 60)).isFalse();

        Long ttl = REDIS.getExpire("rate-limit:integration:login:127.0.0.1");
        assertThat(ttl).isNotNull().isBetween(1L, 60L);
    }

    @Test
    void tokenRevocationPersistsWithBoundedTtl() {
        TokenBlacklistService blacklist = new TokenBlacklistService(REDIS);
        long expiration = System.currentTimeMillis() + Duration.ofMinutes(5).toMillis();

        blacklist.revoke("integration-jti", expiration);

        assertThat(blacklist.isRevoked("integration-jti")).isTrue();
        Long ttl = REDIS.getExpire("jwt:blacklist:integration-jti");
        assertThat(ttl).isNotNull().isBetween(1L, Duration.ofMinutes(5).toSeconds());
    }

    @Test
    void userCutoffRevokesOnlyOlderTokens() {
        TokenBlacklistService blacklist = new TokenBlacklistService(REDIS);
        long issuedBeforeCutoff = System.currentTimeMillis() - 1_000;

        blacklist.revokeUserBefore(42L, Duration.ofHours(1).toMillis());

        assertThat(blacklist.isUserTokenRevoked(42L, issuedBeforeCutoff)).isTrue();
        assertThat(blacklist.isUserTokenRevoked(42L, System.currentTimeMillis() + 1_000)).isFalse();
    }

    @Test
    void tokenIssuedInTheSameSecondAfterTheCutoffIsNotRevoked() {
        TokenBlacklistService blacklist = new TokenBlacklistService(REDIS);
        REDIS.opsForValue().set("jwt:user-cutoff:42", "1790000000750");

        // 改密后同一秒内重新登录：iat 只到秒，截成 ...000，仍是改密后的新 token
        assertThat(blacklist.isUserTokenRevoked(42L, 1_790_000_000_000L)).isFalse();
        assertThat(blacklist.isUserTokenRevoked(42L, 1_789_999_999_000L)).isTrue();
    }

    @Test
    void malformedUserCutoffFailsClosed() {
        TokenBlacklistService blacklist = new TokenBlacklistService(REDIS);
        REDIS.opsForValue().set("jwt:user-cutoff:42", "not-a-timestamp");

        assertThat(blacklist.isUserTokenRevoked(42L, System.currentTimeMillis())).isTrue();
    }

    private static LettuceConnectionFactory connectionFactory() {
        RedisStandaloneConfiguration configuration = new RedisStandaloneConfiguration(
                RedisIntegrationServer.host(), RedisIntegrationServer.port());
        LettuceConnectionFactory factory = new LettuceConnectionFactory(configuration);
        factory.afterPropertiesSet();
        return factory;
    }
}
