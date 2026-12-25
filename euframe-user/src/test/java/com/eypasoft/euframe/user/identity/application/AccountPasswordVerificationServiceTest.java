package com.eypasoft.euframe.user.identity.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.security.RateLimiter;
import com.eypasoft.euframe.user.identity.application.port.out.AccountCredentialStore;
import com.eypasoft.euframe.user.identity.application.port.out.AccountCredentialStore.Account;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AccountPasswordVerificationServiceTest {

    private final AccountCredentialStore accounts = mock(AccountCredentialStore.class);
    private final PasswordEncoder encoder = new BCryptPasswordEncoder(4);
    private final RateLimiter limiter = mock(RateLimiter.class);
    private final AccountPasswordVerificationService verifier =
            new AccountPasswordVerificationService(accounts, encoder, limiter);

    @Test
    void acceptsMatchingPasswordForActiveAccountAndRejectsMismatchOrInactiveAccount() {
        Map<String, Integer> counters = new HashMap<>();
        when(limiter.tryAcquire(anyString(), anyInt(), anyLong())).thenAnswer(inv -> {
            String key = inv.getArgument(0);
            int limit = inv.getArgument(1);
            int next = counters.merge(key, 1, Integer::sum);
            return next <= limit;
        });
        when(limiter.isExhausted(anyString(), anyInt())).thenAnswer(inv -> {
            String key = inv.getArgument(0);
            int limit = inv.getArgument(1);
            return counters.getOrDefault(key, 0) >= limit;
        });

        String hash = encoder.encode("CorrectPass123!");
        when(accounts.findById(42L)).thenReturn(Optional.of(
                new Account(42L, "shopkeeper", "shop@example.test", hash, true)));
        when(accounts.findById(43L)).thenReturn(Optional.of(
                new Account(43L, "banned_shop", "banned@example.test", hash, false)));

        assertThatCode(() -> verifier.verifyCurrentPassword(42L, "CorrectPass123!"))
                .doesNotThrowAnyException();

        assertThatThrownBy(() -> verifier.verifyCurrentPassword(43L, "CorrectPass123!"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getStatus())
                .isEqualTo(403);

        for (int attempt = 1; attempt <= 5; attempt++) {
            assertThatThrownBy(() -> verifier.verifyCurrentPassword(42L, "WrongPass"))
                    .isInstanceOf(BusinessException.class)
                    .extracting(ex -> ((BusinessException) ex).getStatus())
                    .isEqualTo(403);
        }
        assertThatThrownBy(() -> verifier.verifyCurrentPassword(42L, "WrongPass"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getStatus())
                .isEqualTo(429);

        // Even supplying the genuine password while locked out must short-circuit with 429 before BCrypt evaluation.
        assertThatThrownBy(() -> verifier.verifyCurrentPassword(42L, "CorrectPass123!"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getStatus())
                .isEqualTo(429);
    }
}
