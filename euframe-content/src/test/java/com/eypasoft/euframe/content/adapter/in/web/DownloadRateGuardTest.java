package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider.DownloadPolicy;
import com.eypasoft.euframe.security.RateLimiter;
import com.eypasoft.euframe.content.application.port.out.ViewerAccessPassPort;
import com.eypasoft.euframe.content.api.model.ContentRating;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DownloadRateGuardTest {

    private final RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
    private final RateLimiter rateLimiter = mock(RateLimiter.class);
    private final ViewerAccessPassPort accessPasses = mock(ViewerAccessPassPort.class);
    private final DownloadRateGuard guard = new DownloadRateGuard(settings, rateLimiter, accessPasses);

    private void withPolicy(boolean requireLogin, int stdMinute, int stdHour, int passMinute, int passHour, int ipPerHour) {
        when(settings.downloadPolicy()).thenReturn(new DownloadPolicy(
                requireLogin,
                new DownloadPolicy.Tier(stdMinute, stdHour),
                new DownloadPolicy.Tier(passMinute, passHour),
                ipPerHour, java.util.List.of()));
    }

    @Test
    void rejectsAnonymousWithUnauthorizedWhenLoginRequired() {
        withPolicy(true, 20, 200, 60, 600, 400);
        assertThatThrownBy(() -> guard.enforce(null, "1.1.1.1"))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getStatus()).isEqualTo(401));
    }

    @Test
    void allowsAnonymousWithinIpLimitWhenLoginNotRequired() {
        withPolicy(false, 20, 200, 60, 600, 400);
        when(rateLimiter.tryAcquire(eq("download:anon:min:1.1.1.1"), eq(20), eq(60L))).thenReturn(true);
        when(rateLimiter.tryAcquire(eq("download:ip:hour:1.1.1.1"), eq(400), eq(3600L))).thenReturn(true);
        assertThatCode(() -> guard.enforce(null, "1.1.1.1")).doesNotThrowAnyException();
    }

    @Test
    void standardUserIsLimitedByTheStandardTier() {
        withPolicy(true, 20, 200, 60, 600, 400);
        when(accessPasses.activePassRating(7L)).thenReturn(Optional.empty());
        // 标准档分钟窗用 20 —— 超限即 429
        when(rateLimiter.tryAcquire(eq("download:user:min:7"), eq(20), eq(60L))).thenReturn(false);
        assertThatThrownBy(() -> guard.enforce(7L, "1.1.1.1"))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getStatus()).isEqualTo(429));
    }

    @Test
    void passHolderUsesTheMoreGenerousPassTier() {
        withPolicy(true, 20, 200, 60, 600, 400);
        when(accessPasses.activePassRating(7L)).thenReturn(Optional.of(ContentRating.ADULT));
        // 只 stub 通行证档的 60/600；若 Guard 错用了标准档 20/200，未 stub 的键默认 false 会导致 429，
        // 因此「不抛异常」本身证明用的是通行证档。
        when(rateLimiter.tryAcquire(eq("download:user:min:7"), eq(60), eq(60L))).thenReturn(true);
        when(rateLimiter.tryAcquire(eq("download:user:hour:7"), eq(600), eq(3600L))).thenReturn(true);
        when(rateLimiter.tryAcquire(eq("download:ip:hour:1.1.1.1"), eq(400), eq(3600L))).thenReturn(true);
        assertThatCode(() -> guard.enforce(7L, "1.1.1.1")).doesNotThrowAnyException();
    }

    @Test
    void rejectsWithTooManyRequestsWhenIpPerHourExceeded() {
        withPolicy(true, 20, 200, 60, 600, 400);
        when(accessPasses.activePassRating(7L)).thenReturn(Optional.empty());
        when(rateLimiter.tryAcquire(anyString(), anyInt(), anyLong())).thenReturn(true);
        when(rateLimiter.tryAcquire(eq("download:ip:hour:1.1.1.1"), eq(400), eq(3600L))).thenReturn(false);
        assertThatThrownBy(() -> guard.enforce(7L, "1.1.1.1"))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getStatus()).isEqualTo(429));
    }

    @Test
    void skipsIpDimensionWhenClientIpMissing() {
        withPolicy(true, 20, 200, 60, 600, 400);
        when(accessPasses.activePassRating(7L)).thenReturn(Optional.empty());
        when(rateLimiter.tryAcquire(anyString(), anyInt(), anyLong())).thenReturn(true);
        assertThatCode(() -> guard.enforce(7L, "")).doesNotThrowAnyException();
    }

    @Test
    void previewEnforcesConfigurableStandardPassAndAnonymousTiersWhileZeroMeansUnlimited() {
        when(settings.downloadPolicy()).thenReturn(new DownloadPolicy(
                true,
                new DownloadPolicy.Tier(20, 200),
                new DownloadPolicy.Tier(60, 600),
                400,
                new DownloadPolicy.Tier(120, 1200),
                new DownloadPolicy.Tier(300, 3000),
                2000,
                java.util.List.of()));
        when(accessPasses.activePassRating(7L)).thenReturn(Optional.of(ContentRating.ADULT));
        when(rateLimiter.tryAcquire(eq("media-preview:user:min:7"), eq(300), eq(60L))).thenReturn(true);
        when(rateLimiter.tryAcquire(eq("media-preview:user:hour:7"), eq(3000), eq(3600L))).thenReturn(true);
        when(rateLimiter.tryAcquire(eq("media-preview:ip:hour:2.2.2.2"), eq(2000), eq(3600L))).thenReturn(true);
        assertThatCode(() -> guard.enforcePreview(7L, "2.2.2.2")).doesNotThrowAnyException();

        when(rateLimiter.tryAcquire(eq("media-preview:anon:min:3.3.3.3"), eq(120), eq(60L))).thenReturn(false);
        assertThatThrownBy(() -> guard.enforcePreview(null, "3.3.3.3"))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getStatus()).isEqualTo(429));

        when(settings.downloadPolicy()).thenReturn(new DownloadPolicy(
                true,
                new DownloadPolicy.Tier(20, 200),
                new DownloadPolicy.Tier(60, 600),
                400,
                new DownloadPolicy.Tier(0, 0),
                new DownloadPolicy.Tier(0, 0),
                0,
                java.util.List.of()));
        assertThatCode(() -> guard.enforcePreview(null, "3.3.3.3")).doesNotThrowAnyException();
        assertThatCode(() -> guard.enforcePreview(8L, "3.3.3.3")).doesNotThrowAnyException();
    }
}
