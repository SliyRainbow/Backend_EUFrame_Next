package com.eypasoft.euframe.system.service;

import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RuntimeSettingsProviderImplTest {

    private final SysConfigService configs = mock(SysConfigService.class);
    private final RuntimeSettingsProviderImpl provider = new RuntimeSettingsProviderImpl(configs);

    @Test
    void allowsCommentsOnlyForExplicitBooleanTrue() {
        when(configs.getConfig("content_policy")).thenReturn(Map.of("allowComments", true));
        assertThat(provider.allowComments()).isTrue();

        when(configs.getConfig("content_policy")).thenReturn(Map.of("allowComments", false));
        assertThat(provider.allowComments()).isFalse();
    }

    @Test
    void deniesCommentsWhenSettingIsMissingOrHasInvalidType() {
        when(configs.getConfig("content_policy")).thenReturn(Collections.emptyMap());
        assertThat(provider.allowComments()).isFalse();

        when(configs.getConfig("content_policy")).thenReturn(Map.of("allowComments", "true"));
        assertThat(provider.allowComments()).isFalse();

        when(configs.getConfig("content_policy")).thenReturn(Map.of("allowComments", 1));
        assertThat(provider.allowComments()).isFalse();
    }

    @Test
    void deniesCommentsWhenConfigReadFails() {
        when(configs.getConfig("content_policy")).thenThrow(new IllegalStateException("database unavailable"));

        assertThat(provider.allowComments()).isFalse();
    }

    @Test
    void keepsExistingDanmakuDefaultAndParsingPolicy() {
        when(configs.getConfig("content_policy")).thenReturn(Collections.emptyMap());
        assertThat(provider.allowDanmaku()).isTrue();

        when(configs.getConfig("content_policy")).thenReturn(Map.of("allowDanmaku", "true"));
        assertThat(provider.allowDanmaku()).isTrue();
    }

    @Test
    void downloadPolicyFallsBackToSafeDefaultsWhenUnset() {
        when(configs.getConfig("download_policy")).thenReturn(Collections.emptyMap());
        var policy = provider.downloadPolicy();
        assertThat(policy.requireLogin()).isTrue();
        assertThat(policy.standard().perMinute()).isEqualTo(20);
        assertThat(policy.standard().perHour()).isEqualTo(200);
        assertThat(policy.pass().perMinute()).isEqualTo(60);
        assertThat(policy.pass().perHour()).isEqualTo(600);
        assertThat(policy.ipPerHour()).isEqualTo(400);
    }

    @Test
    void downloadPolicyReadsAdminConfiguredValuesForBothTiers() {
        when(configs.getConfig("download_policy")).thenReturn(Map.of(
                "requireLogin", false, "userPerMinute", 50, "userPerHour", 500,
                "passPerMinute", 120, "passPerHour", 1200, "ipPerHour", 1000));
        var policy = provider.downloadPolicy();
        assertThat(policy.requireLogin()).isFalse();
        assertThat(policy.standard().perMinute()).isEqualTo(50);
        assertThat(policy.standard().perHour()).isEqualTo(500);
        assertThat(policy.pass().perMinute()).isEqualTo(120);
        assertThat(policy.pass().perHour()).isEqualTo(1200);
        assertThat(policy.ipPerHour()).isEqualTo(1000);
    }

    @Test
    void downloadPolicyClampsNonPositiveLimitsToDefaults() {
        // RateLimiter 把 limit<=0 当作放行；0/负数必须回退默认，避免被误配成"下载不限速"。
        when(configs.getConfig("download_policy")).thenReturn(Map.of(
                "userPerMinute", 0, "userPerHour", -5, "passPerMinute", -1, "ipPerHour", 1000));
        var policy = provider.downloadPolicy();
        assertThat(policy.standard().perMinute()).isEqualTo(20);
        assertThat(policy.standard().perHour()).isEqualTo(200);
        assertThat(policy.pass().perMinute()).isEqualTo(60);
        assertThat(policy.ipPerHour()).isEqualTo(1000);
    }

    @Test
    void downloadPolicyReturnsDefaultsWhenConfigReadFails() {
        when(configs.getConfig("download_policy")).thenThrow(new IllegalStateException("database unavailable"));
        assertThat(provider.downloadPolicy().requireLogin()).isTrue();
        assertThat(provider.downloadPolicy().standard().perMinute()).isEqualTo(20);
        assertThat(provider.downloadPolicy().pass().perMinute()).isEqualTo(60);
    }
}
