package com.eypasoft.euframe.system.service;

import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;

import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import com.eypasoft.euframe.common.model.UploadCategory;
import com.eypasoft.euframe.common.model.UploadPolicy;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RuntimeSettingsProviderImplTest {

    @Test
    void accessPolicyReadFailuresAreUnavailableInsteadOfPermissiveDefaults() {
        when(configs.getConfig(org.mockito.ArgumentMatchers.anyString()))
                .thenThrow(new org.springframework.dao.DataAccessResourceFailureException("test unavailable"));
        for (Runnable read : List.<Runnable>of(provider::communityPolicy, provider::featureModules, provider::maintenance)) {
            assertThatThrownBy(read::run).isInstanceOfSatisfying(BusinessException.class,
                    failure -> assertThat(failure.getStatus()).isEqualTo(503));
        }
    }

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

    @Test
    void globalBlocklistAppliesAcrossMediaKindsWhileSizesRemainIndependent() {
        when(configs.getConfig("upload_policy")).thenReturn(Map.of(
                "extensionMode", "BLOCKLIST", "extensions", List.of(".APK", "txt", "ttml"),
                "imageMaxSizeMb", 1024, "videoMaxSizeMb", 5120,
                "audioMaxSizeMb", 2048, "archiveMaxSizeMb", 10240));

        UploadPolicy policy = provider.uploadPolicy();

        assertThat(policy.rule(UploadCategory.ARCHIVE).extensions()).containsExactly("zip", "7z", "rar");
        assertThat(policy.rule(UploadCategory.DOCUMENT).extensions()).containsExactly("pdf");
        assertThat(policy.rule(UploadCategory.LYRICS).extensions()).containsExactly("lrc");
        assertThat(policy.rule(UploadCategory.SUBTITLE).extensions()).containsExactly("vtt", "srt");
        assertThat(policy.rule(UploadCategory.IMAGE).maxBytes()).isEqualTo(1024L * 1024 * 1024);
        assertThat(policy.rule(UploadCategory.SITE_IMAGE)).isEqualTo(policy.rule(UploadCategory.IMAGE));
        assertThat(policy.rule(UploadCategory.VIDEO).maxBytes()).isEqualTo(5L * 1024 * 1024 * 1024);
        assertThat(policy.rule(UploadCategory.AUDIO).maxBytes()).isEqualTo(2L * 1024 * 1024 * 1024);
        assertThat(policy.rule(UploadCategory.ARCHIVE).maxBytes()).isEqualTo(10L * 1024 * 1024 * 1024);
        assertThat(policy.rules().values()).allSatisfy(rule -> assertThat(rule.allows("exe")).isFalse());
    }

    @Test
    void globalAllowlistStillRequiresTheFormatToBelongToTheRequestedMediaKind() {
        when(configs.getConfig("upload_policy")).thenReturn(Map.of(
                "extensionMode", "ALLOWLIST", "extensions", List.of("PNG", "mp4")));
        UploadPolicy policy = provider.uploadPolicy();

        assertThat(policy.rule(UploadCategory.IMAGE).extensions()).containsExactly("png");
        assertThat(policy.rule(UploadCategory.SITE_IMAGE).extensions()).containsExactly("png");
        assertThat(policy.rule(UploadCategory.VIDEO).extensions()).containsExactly("mp4");
        assertThat(policy.rule(UploadCategory.ARCHIVE).closed()).isTrue();
        assertThat(policy.rule(UploadCategory.IMAGE).allows("mp4")).isFalse();
    }

    @Test
    void anEmptyAllowlistClosesUploadsAndAnEmptyBlocklistKeepsSupportedFormats() {
        when(configs.getConfig("upload_policy")).thenReturn(Map.of("extensionMode", "ALLOWLIST", "extensions", List.of()));
        assertThat(provider.uploadPolicy().rules().values()).allSatisfy(rule -> assertThat(rule.closed()).isTrue());

        when(configs.getConfig("upload_policy")).thenReturn(Map.of("extensionMode", "BLOCKLIST", "extensions", List.of()));
        assertThat(provider.uploadPolicy()).isEqualTo(UploadPolicy.defaults());
        when(configs.getConfig("upload_policy")).thenReturn(Map.of("extensionMode", "BLOCKLIST"));
        assertThat(provider.uploadPolicy()).isEqualTo(UploadPolicy.defaults());

        when(configs.getConfig("upload_policy")).thenReturn(Map.of(
                "extensionMode", "BLOCKLIST", "extensions", UploadCategory.supportedExtensions()));
        assertThat(provider.uploadPolicy().rules().values()).allSatisfy(rule -> assertThat(rule.closed()).isTrue());
    }

    @Test
    void malformedGlobalListsDoNotReopenAnyCategory() {
        for (Map<String, Object> invalid : List.<Map<String, Object>>of(
                Map.of("extensionMode", "unknown"), Collections.singletonMap("extensionMode", null),
                Collections.singletonMap("extensions", null), Map.of("extensions", List.of("png", "html")),
                Map.of("extensionMode", "BLOCKLIST", "extensions", "apk"))) {
            when(configs.getConfig("upload_policy")).thenReturn(invalid);
            assertThat(provider.uploadPolicy().rules().values()).allSatisfy(rule -> assertThat(rule.closed()).isTrue());
        }
    }

    @Test
    void legacyListsMergeConservativelyIncludingSharedSuffixesAndSiteImages() {
        when(configs.getConfig("upload_policy")).thenReturn(Map.of(
                "subtitleExtensions", List.of("vtt"), "lyricsExtensions", List.of("ttml", "txt"),
                "imageExtensions", List.of("png", "jpg"), "siteImageExtensions", List.of("png"),
                "imageMaxSizeMb", 25, "siteImageMaxSizeMb", 5));
        UploadPolicy policy = provider.uploadPolicy();

        assertThat(policy.rule(UploadCategory.LYRICS).extensions()).containsExactly("txt");
        assertThat(policy.rule(UploadCategory.IMAGE).extensions()).containsExactly("png");
        assertThat(policy.rule(UploadCategory.IMAGE).maxBytes()).isEqualTo(5L * 1024 * 1024);
        assertThat(policy.rule(UploadCategory.SITE_IMAGE)).isEqualTo(policy.rule(UploadCategory.IMAGE));
    }

    @Test
    void globalRulesSupersedeRetiredPerCategoryListsAndTheSeparateSiteImageLimit() {
        when(configs.getConfig("upload_policy")).thenReturn(Map.of(
                "extensionMode", "BLOCKLIST", "extensions", List.of("apk"),
                "imageMaxSizeMb", 1024, "siteImageMaxSizeMb", 1, "imageExtensions", List.of()));
        UploadPolicy policy = provider.uploadPolicy();

        assertThat(policy.rule(UploadCategory.SITE_IMAGE).maxBytes()).isEqualTo(1024L * 1024 * 1024);
        assertThat(policy.rule(UploadCategory.IMAGE).extensions()).containsExactlyElementsOf(UploadCategory.IMAGE.defaultExtensions());
    }

    @Test
    void closesCategoriesWithInvalidConfigurationWithoutAffectingOtherRules() {
        when(configs.getConfig("upload_policy")).thenReturn(Map.of(
                "imageExtensions", List.of("png", "svg"),
                "imageMaxSizeMb", 999_999,
                "audioExtensions", List.of("mp3")));

        UploadPolicy policy = provider.uploadPolicy();

        assertThat(policy.rule(UploadCategory.IMAGE).closed()).isTrue();
        assertThat(policy.rule(UploadCategory.AUDIO).extensions()).containsExactly("mp3");
        assertThat(policy.rule(UploadCategory.VIDEO)).isEqualTo(UploadPolicy.Rule.defaults(UploadCategory.VIDEO));
    }

    @Test
    void unavailableUploadSettingsDoNotReopenUploadsAndRemainRetryable() {
        when(configs.getConfig("upload_policy")).thenThrow(new IllegalStateException("database unavailable"));

        assertThatThrownBy(provider::uploadPolicy).isInstanceOfSatisfying(BusinessException.class,
                failure -> assertThat(failure.getStatus()).isEqualTo(503));
    }

    @Test
    void missingUploadSettingsRetainTheDocumentedInitialRules() {
        when(configs.getConfig("upload_policy")).thenReturn(Map.of());
        assertThat(provider.uploadPolicy()).isEqualTo(UploadPolicy.defaults());
    }

    @Test
    void invalidSizeOrExplicitNullDisablesTheAffectedCategory() {
        when(configs.getConfig("upload_policy")).thenReturn(Map.of("imageExtensions", List.of("png"), "imageMaxSizeMb", -1));
        assertThat(provider.uploadPolicy().rule(UploadCategory.IMAGE).closed()).isTrue();

        when(configs.getConfig("upload_policy")).thenReturn(Collections.singletonMap("imageExtensions", null));
        assertThat(provider.uploadPolicy().rule(UploadCategory.IMAGE).closed()).isTrue();

        when(configs.getConfig("upload_policy")).thenReturn(Collections.singletonMap("imageMaxSizeMb", null));
        assertThat(provider.uploadPolicy().rule(UploadCategory.IMAGE).closed()).isTrue();
    }

    @Test
    void nullConfigurationResponseDoesNotActLikeAnUnconfiguredSite() {
        when(configs.getConfig("upload_policy")).thenReturn(null);
        assertThatThrownBy(provider::uploadPolicy).isInstanceOfSatisfying(BusinessException.class,
                failure -> assertThat(failure.getStatus()).isEqualTo(503));
    }

    @Test
    void cachesCompiledSensitiveWordMatcherUntilWordListChanges() {
        when(configs.getConfig("content_policy")).thenReturn(Map.of("sensitiveWords", "违禁词一\n违禁词二", "commentRequireReview", true));

        var first = provider.sensitiveWordMatcher();
        var second = provider.sensitiveWordMatcher();
        assertThat(first).isSameAs(second);
        assertThat(first.containsSensitiveWord("包含违禁词一")).isTrue();
        assertThat(provider.commentRequireReview()).isTrue();

        when(configs.getConfig("content_policy")).thenReturn(Map.of("sensitiveWords", "新违禁词"));
        var updated = provider.sensitiveWordMatcher();
        assertThat(updated).isNotSameAs(first);
        assertThat(updated.containsSensitiveWord("包含违禁词一")).isFalse();
        assertThat(updated.containsSensitiveWord("包含新违禁词")).isTrue();
    }

    @Test
    void exposesUserCommunityModuleMallAndMaintenancePolicies() {
        when(configs.getConfig("user_policy")).thenReturn(Map.of(
                "allowGuestBrowse", false,
                "allowChangeUsername", false,
                "defaultRole", "EDITOR",
                "usernameMinLength", 6,
                "passwordMinLength", 12
        ));
        when(configs.getConfig("community_policy")).thenReturn(Map.of(
                "allowNewThreads", false,
                "threadRequireReview", true,
                "allowGuestView", false,
                "dailyPostLimit", 15,
                "minLevelToPost", 3
        ));
        when(configs.getConfig("feature_modules")).thenReturn(Map.of(
                "video", false,
                "market", false,
                "search", false
        ));
        when(configs.getConfig("mall_policy")).thenReturn(Map.of("mallEnabled", true));
        when(configs.getConfig("announcement")).thenReturn(Map.of(
                "maintenanceMode", true,
                "maintenanceNotice", "  系统升级中  "
        ));

        assertThat(provider.allowGuestBrowse()).isFalse();
        assertThat(provider.allowChangeUsername()).isFalse();
        assertThat(provider.defaultRole()).isEqualTo("EDITOR");
        assertThat(provider.usernameMinLength()).isEqualTo(6);
        assertThat(provider.passwordMinLength()).isEqualTo(12);
        assertThat(provider.communityPolicy()).isEqualTo(
                new RuntimeSettingsProvider.CommunityPolicy(false, true, false, 15, 3));
        assertThat(provider.featureModules().video()).isFalse();
        assertThat(provider.featureModules().music()).isTrue();
        assertThat(provider.featureModules().search()).isFalse();
        assertThat(provider.mallEnabled()).isFalse();
        assertThat(provider.maintenance().enabled()).isTrue();
        assertThat(provider.maintenance().notice()).isEqualTo("系统升级中");
    }
}
