package com.eypasoft.euframe.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class TokenBlacklistServiceTest {

    private StringRedisTemplate redisTemplate;
    private ValueOperations<String, String> valueOps;
    private TokenBlacklistService service;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        redisTemplate = mock(StringRedisTemplate.class);
        valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        service = new TokenBlacklistService(redisTemplate);
    }

    @Test
    void isTokenRevokedBatchesBothChecksIntoSingleMultiGetWhenActive() {
        List<String> keys = List.of("jwt:blacklist:jti-1", "jwt:user-cutoff:42");
        when(valueOps.multiGet(keys)).thenReturn(Arrays.asList(null, null));

        boolean revoked = service.isTokenRevoked("jti-1", 42L, 1_790_000_000_000L);

        assertThat(revoked).isFalse();
        verify(valueOps).multiGet(keys);
        verify(redisTemplate, never()).hasKey("jwt:blacklist:jti-1");
        verify(valueOps, never()).get("jwt:user-cutoff:42");
    }

    @Test
    void isTokenRevokedReturnsTrueWhenJtiKeyExistsInMultiGet() {
        List<String> keys = List.of("jwt:blacklist:jti-1", "jwt:user-cutoff:42");
        when(valueOps.multiGet(keys)).thenReturn(Arrays.asList("1", null));

        boolean revoked = service.isTokenRevoked("jti-1", 42L, 1_790_000_000_000L);

        assertThat(revoked).isTrue();
        verify(valueOps).multiGet(keys);
    }

    @Test
    void isTokenRevokedRespectsPerSecondCutoffBoundary() {
        List<String> keys = List.of("jwt:blacklist:jti-1", "jwt:user-cutoff:42");
        when(valueOps.multiGet(keys)).thenReturn(Arrays.asList(null, "1790000000750"));

        assertThat(service.isTokenRevoked("jti-1", 42L, 1_790_000_000_000L)).isFalse();
        assertThat(service.isTokenRevoked("jti-1", 42L, 1_789_999_999_000L)).isTrue();
    }

    @Test
    void isTokenRevokedFailsClosedOnMalformedCutoff() {
        List<String> keys = List.of("jwt:blacklist:jti-1", "jwt:user-cutoff:42");
        when(valueOps.multiGet(keys)).thenReturn(Arrays.asList(null, "not-a-timestamp"));

        assertThat(service.isTokenRevoked("jti-1", 42L, 1_790_000_000_000L)).isTrue();
    }

    @Test
    void isTokenRevokedFailsClosedWhenMultiGetReturnsNullOrShortList() {
        List<String> keys = List.of("jwt:blacklist:jti-1", "jwt:user-cutoff:42");
        when(valueOps.multiGet(keys)).thenReturn(null);
        assertThat(service.isTokenRevoked("jti-1", 42L, 1_790_000_000_000L)).isTrue();

        when(valueOps.multiGet(keys)).thenReturn(List.of("only-one"));
        assertThat(service.isTokenRevoked("jti-1", 42L, 1_790_000_000_000L)).isTrue();
    }

    @Test
    void isTokenRevokedFallsBackToJtiCheckWhenUserCutoffInputsMissing() {
        when(redisTemplate.hasKey("jwt:blacklist:jti-1")).thenReturn(Boolean.TRUE);

        assertThat(service.isTokenRevoked("jti-1", null, 1_790_000_000_000L)).isTrue();
        assertThat(service.isTokenRevoked("jti-1", 42L, 0L)).isTrue();
        verify(valueOps, never()).multiGet(org.mockito.ArgumentMatchers.anyList());
    }

    @Test
    void isTokenRevokedFallsBackToUserCutoffCheckWhenJtiMissingOrBlank() {
        when(valueOps.get("jwt:user-cutoff:42")).thenReturn("1790000000750");

        assertThat(service.isTokenRevoked(null, 42L, 1_789_999_999_000L)).isTrue();
        assertThat(service.isTokenRevoked("   ", 42L, 1_790_000_000_000L)).isFalse();
        verify(valueOps, never()).multiGet(org.mockito.ArgumentMatchers.anyList());
    }

    @Test
    void isTokenRevokedSkipsRedisWhenNeitherInputIsPresent() {
        assertThat(service.isTokenRevoked(null, null, 0L)).isFalse();
        assertThat(service.isTokenRevoked(" ", 42L, -1L)).isFalse();
        verifyNoInteractions(redisTemplate);
    }

    @Test
    void revokeStoresJtiWithPositiveDuration() {
        long expirationMs = System.currentTimeMillis() + 60_000L;

        service.revoke("jti-1", expirationMs);

        ArgumentCaptor<Duration> ttlCaptor = ArgumentCaptor.forClass(Duration.class);
        verify(valueOps).set(eq("jwt:blacklist:jti-1"), eq("1"), ttlCaptor.capture());
        assertThat(ttlCaptor.getValue())
                .isGreaterThan(Duration.ZERO)
                .isLessThanOrEqualTo(Duration.ofMillis(60_000L));
    }

    @Test
    void revokeSkipsBlankJtiAndExpiredToken() {
        service.revoke(null, System.currentTimeMillis() + 60_000L);
        service.revoke("   ", System.currentTimeMillis() + 60_000L);
        service.revoke("jti-expired", System.currentTimeMillis() - 1_000L);

        verifyNoInteractions(redisTemplate);
    }

    @Test
    void revokeUserBeforeStoresCutoffWithBoundedDuration() {
        service.revokeUserBefore(null, 120_000L);
        verifyNoInteractions(redisTemplate);

        long beforeCall = System.currentTimeMillis();
        service.revokeUserBefore(42L, 10_000L);
        long afterCall = System.currentTimeMillis();

        ArgumentCaptor<String> cutoffCaptor = ArgumentCaptor.forClass(String.class);
        verify(valueOps).set(eq("jwt:user-cutoff:42"), cutoffCaptor.capture(), eq(Duration.ofMillis(60_000L)));
        long recordedCutoff = Long.parseLong(cutoffCaptor.getValue());
        assertThat(recordedCutoff).isBetween(beforeCall, afterCall);
    }
}
