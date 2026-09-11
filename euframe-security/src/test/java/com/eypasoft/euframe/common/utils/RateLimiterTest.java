package com.eypasoft.euframe.common.utils;

import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RateLimiterTest {

    @Test
    void executesIncrementAndExpiryAsOneLuaOperation() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.execute(any(RedisScript.class), anyList(), eq("60"))).thenReturn(3L);

        assertThat(new RateLimiter(redis).tryAcquire("auth:login:ip:127.0.0.1", 3, 60)).isTrue();
        assertThat(new RateLimiter(redis).tryAcquire("auth:login:ip:127.0.0.1", 2, 60)).isFalse();
    }

    @Test
    void fallsBackToBoundedLocalLimitWhenRedisIsUnavailable() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.execute(any(RedisScript.class), anyList(), any(String.class)))
                .thenThrow(new QueryTimeoutException("redis timeout"));

        RateLimiter limiter = new RateLimiter(redis);
        assertThat(limiter.tryAcquire("auth:login:ip:127.0.0.1", 2, 60)).isTrue();
        assertThat(limiter.tryAcquire("auth:login:ip:127.0.0.1", 2, 60)).isTrue();
        assertThat(limiter.tryAcquire("auth:login:ip:127.0.0.1", 2, 60)).isFalse();
    }

    @Test
    void fallsBackLocallyWhenRedisReturnsNoResult() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.execute(any(RedisScript.class), anyList(), any(String.class))).thenReturn(null);

        RateLimiter limiter = new RateLimiter(redis);
        assertThat(limiter.tryAcquire("auth:register:ip:127.0.0.1", 1, 60)).isTrue();
        assertThat(limiter.tryAcquire("auth:register:ip:127.0.0.1", 1, 60)).isFalse();
    }
}
