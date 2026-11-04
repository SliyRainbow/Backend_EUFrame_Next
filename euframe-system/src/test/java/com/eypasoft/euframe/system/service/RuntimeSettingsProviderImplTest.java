package com.eypasoft.euframe.system.service;

import org.junit.jupiter.api.Test;

import com.eypasoft.euframe.common.model.UploadCategory;
import com.eypasoft.euframe.common.model.UploadPolicy;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RuntimeSettingsProviderImplTest {

    private final SysConfigService configs = mock(SysConfigService.class);
    private final RuntimeSettingsProviderImpl provider = new RuntimeSettingsProviderImpl(configs, mock(SystemConfigurationSecrets.class));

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

    /** 站点规则：TEEN 及以上要有通行证。没配置时游客和登录用户都只到 GENERAL，登录本身不抬高分级。 */
    @Test
    void ratingCeilingsDefaultToGeneralForGuestsAndMembersAlike() {
        when(configs.getConfig("content_policy")).thenReturn(Collections.emptyMap());

        assertThat(provider.guestViewerRating()).isEqualTo("GENERAL");
        assertThat(provider.defaultViewerRating()).isEqualTo("GENERAL");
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
    void downloadLinkHostsDefaultToTheBuiltInListAndMatchSubdomainsOnly() {
        when(configs.getConfig("download_policy")).thenReturn(Collections.emptyMap());
        var policy = provider.downloadPolicy();
        assertThat(policy.linkHosts()).contains("pan.baidu.com", "alipan.com", "itch.io");
        assertThat(policy.allowsLinkHost("www.alipan.com")).isTrue();
        assertThat(policy.allowsLinkHost("someone.itch.io")).isTrue();
        assertThat(policy.allowsLinkHost("PAN.BAIDU.COM.")).isTrue();
        assertThat(policy.allowsLinkHost("pan.baidu.com.evil.example")).isFalse();
        assertThat(policy.allowsLinkHost("notalipan.com")).isFalse();
    }

    @Test
    void downloadLinkHostsReadTheAdminListAndFallBackWhenBlankOrBroken() {
        when(configs.getConfig("download_policy")).thenReturn(Map.of("linkHosts", "https://Pan.Quark.cn/\n*.example.org, pan.quark.cn"));
        assertThat(provider.downloadPolicy().linkHosts()).containsExactly("pan.quark.cn", "example.org");

        when(configs.getConfig("download_policy")).thenReturn(Map.of("linkHosts", "   "));
        assertThat(provider.downloadPolicy().linkHosts()).isEqualTo(DownloadLinkHosts.DEFAULTS);
        when(configs.getConfig("download_policy")).thenReturn(Map.of("linkHosts", "not a host!"));
        assertThat(provider.downloadPolicy().linkHosts()).isEqualTo(DownloadLinkHosts.DEFAULTS);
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

    @Test
    void readsTheConfiguredUploadRules() {
        when(configs.getConfig("upload_policy")).thenReturn(Map.of(
                "imageExtensions", List.of("webp", "png"),
                "imageMaxSizeMb", 30,
                "archiveExtensions", List.of()));

        UploadPolicy policy = provider.uploadPolicy();

        assertThat(policy.rule(UploadCategory.IMAGE).extensions()).containsExactly("png", "webp");
        assertThat(policy.rule(UploadCategory.IMAGE).maxBytes()).isEqualTo(30L * 1024 * 1024);
        assertThat(policy.rule(UploadCategory.ARCHIVE).closed()).isTrue();
        assertThat(policy.rule(UploadCategory.VIDEO)).isEqualTo(UploadPolicy.Rule.defaults(UploadCategory.VIDEO));
    }

    /** 坏值只让那一类退回缺省，不牵连别的类别，也不会变成「什么都能传」 */
    @Test
    void fallsBackPerCategoryOnBadValuesAndToDefaultsWhenReadingFails() {
        when(configs.getConfig("upload_policy")).thenReturn(Map.of(
                "imageExtensions", List.of("png", "svg"),
                "imageMaxSizeMb", 999_999,
                "audioExtensions", List.of("mp3")));

        UploadPolicy policy = provider.uploadPolicy();

        assertThat(policy.rule(UploadCategory.IMAGE)).isEqualTo(UploadPolicy.Rule.defaults(UploadCategory.IMAGE));
        assertThat(policy.rule(UploadCategory.AUDIO).extensions()).containsExactly("mp3");

        when(configs.getConfig("upload_policy")).thenThrow(new IllegalStateException("database unavailable"));
        assertThat(provider.uploadPolicy()).isEqualTo(UploadPolicy.defaults());
    }
}
