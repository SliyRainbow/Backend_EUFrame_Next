package com.eypasoft.euframe.system.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.eypasoft.euframe.common.model.UploadCategory;
import com.eypasoft.euframe.common.model.UploadPolicy;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SystemSettingsServiceTest {

    private SysConfigService configs;
    private SystemSettingsService service;
    private RuntimeSettingsProvider runtimeSettings;

    @BeforeEach
    void setUp() {
        configs = mock(SysConfigService.class);
        runtimeSettings = mock(RuntimeSettingsProvider.class);
        when(runtimeSettings.epayFormOrigins()).thenCallRealMethod();
        when(runtimeSettings.downloadPolicy()).thenReturn(new RuntimeSettingsProvider.DownloadPolicy(
                true, new RuntimeSettingsProvider.DownloadPolicy.Tier(1, 1), new RuntimeSettingsProvider.DownloadPolicy.Tier(1, 1),
                1, List.of("pan.baidu.com")));
        when(runtimeSettings.uploadPolicy()).thenReturn(new UploadPolicy(Map.of(
                UploadCategory.ARCHIVE, new UploadPolicy.Rule(List.of("zip", "7z"), 3L * 1024 * 1024 * 1024))));
        service = new SystemSettingsService(configs, runtimeSettings);
        when(configs.getConfig(anyString())).thenReturn(Collections.emptyMap());
    }

    @Test
    void publishesOnlyTheConfiguredPaymentOriginAndRevokesItWhenDisabled() {
        when(runtimeSettings.epay()).thenReturn(new RuntimeSettingsProvider.EpaySettings(true,
                "https://pay.example.test/merchant/", "merchant-id", "private-key", "platform-key", true, false));
        assertThat(service.getPublicSettings().get("payments")).isEqualTo(Map.of("formOrigins", List.of("https://pay.example.test")));
        assertThat(service.getPublicSettings().toString()).doesNotContain("private-key", "platform-key", "merchant-id");
        when(runtimeSettings.epay()).thenReturn(new RuntimeSettingsProvider.EpaySettings(false,
                "https://pay.example.test/merchant/", "merchant-id", "private-key", "platform-key", true, false));
        assertThat(service.getPublicSettings().get("payments")).isEqualTo(Map.of("formOrigins", List.of()));
    }

    @Test
    void publishesTheDownloadLinkHostsSoTheEditorCanValidateBeforeSaving() {
        assertThat(publicContent()).containsEntry("downloadLinkHosts", List.of("pan.baidu.com"));
    }

    @Test
    void publishesOnlyBuyerFacingRechargeFieldsAndDistinguishesMissingFromEmptyPresets() {
        assertThat(service.getPublicSettings().get("recharge")).isEqualTo(
                new RechargeDisplaySettings(List.of("10", "20", "50", "100", "200", "500"), ""));
        when(configs.getConfig("mall_payment")).thenReturn(Map.of("epayPid", "merchant", "epayMerchantPrivateKey", "private",
                "rechargePresetAmounts", List.of("50000.00", "0.01"), "rechargeNotice", "联系本站"));
        assertThat(service.getPublicSettings().get("recharge")).isEqualTo(
                new RechargeDisplaySettings(List.of("50000", "0.01"), "联系本站"));
        when(configs.getConfig("mall_payment")).thenReturn(Map.of("rechargePresetAmounts", List.of(), "rechargeNotice", ""));
        assertThat(service.getPublicSettings().get("recharge")).isEqualTo(new RechargeDisplaySettings(List.of(), ""));
    }

    @Test
    void publishesOnlyEnabledQuoteLibrariesAndHidesEmptyOrDisabledLibraries() {
        assertThat(service.getPublicSettings().get("quotes")).isEqualTo(new SiteQuotesSettings(false, List.of()));
        var entries = List.of(Map.of("text", "  保留喜欢的故事。  ", "source", "  出处  "));
        when(configs.getConfig(SiteQuotesSettings.CONFIG_KEY)).thenReturn(Map.of("enabled", true, "entries", entries));
        assertThat(service.getPublicSettings().get("quotes")).isEqualTo(new SiteQuotesSettings(true,
                List.of(new SiteQuotesSettings.Entry("保留喜欢的故事。", "出处"))));
        when(configs.getConfig(SiteQuotesSettings.CONFIG_KEY)).thenReturn(Map.of("enabled", false, "entries", entries));
        assertThat(service.getPublicSettings().get("quotes")).isEqualTo(new SiteQuotesSettings(false, List.of()));
    }

    @Test
    void preservesAllEntriesOfTheImportedBilingualLibrary() {
        var entries = java.util.stream.IntStream.range(0, 162)
                .mapToObj(i -> Map.of("text", "中文 " + i + "\nEnglish " + i, "source", "")).toList();
        var config = Map.<String, Object>of("enabled", true, "entries", entries);
        SiteQuotesSettings.validate(config);
        when(configs.getConfig(SiteQuotesSettings.CONFIG_KEY)).thenReturn(config);
        var published = (SiteQuotesSettings) service.getPublicSettings().get("quotes");
        assertThat(published.entries()).hasSize(162);
        assertThat(published.entries().getLast().text()).isEqualTo("中文 161\nEnglish 161");
    }

    /** 上传框据此设置可选文件并提前提示；每类都要给出，没配的类别是缺省规则 */
    @Test
    @SuppressWarnings("unchecked")
    void publishesTheUploadRulesOfEveryCategory() {
        Map<String, Object> upload = (Map<String, Object>) service.getPublicSettings().get("upload");

        assertThat(upload).containsOnlyKeys("image", "video", "audio", "subtitle", "lyrics", "archive", "document", "siteImage");
        assertThat(upload.get("archive")).isEqualTo(Map.of("extensions", List.of("zip", "7z"), "maxBytes", 3L * 1024 * 1024 * 1024));
        assertThat(upload.get("image")).isEqualTo(Map.of(
                "extensions", List.of("jpg", "jpeg", "png", "gif", "webp"), "maxBytes", 25L * 1024 * 1024));
    }

    @Test
    @SuppressWarnings("unchecked")
    void publishesTheEffectiveGlobalBlocklistAndOneImageLimitToExistingClients() {
        when(configs.getConfig("upload_policy")).thenReturn(Map.of(
                "extensionMode", "BLOCKLIST", "extensions", List.of("apk", "gif"), "imageMaxSizeMb", 1024));
        var runtime = new RuntimeSettingsProviderImpl(configs, mock(SystemConfigurationSecrets.class));
        Map<String, Object> upload = (Map<String, Object>) new SystemSettingsService(configs, runtime).getPublicSettings().get("upload");

        assertThat(upload.get("archive")).isEqualTo(Map.of(
                "extensions", List.of("zip", "7z", "rar"), "maxBytes", 2L * 1024 * 1024 * 1024));
        assertThat(upload.get("image")).isEqualTo(Map.of(
                "extensions", List.of("jpg", "jpeg", "png", "webp"), "maxBytes", 1024L * 1024 * 1024));
        assertThat(upload.get("siteImage")).isEqualTo(upload.get("image"));
    }

    /** 找回密码、换邮箱的入口据此说明能不能用；不为每次页面渲染去解密 SMTP 密码 */
    @Test
    @SuppressWarnings("unchecked")
    void tellsVisitorsWhetherMailCanBeSentWithoutReadingThePassword() {
        Map<String, Object> registration = (Map<String, Object>) service.getPublicSettings().get("registration");
        assertThat(registration).containsEntry("mailAvailable", false);

        when(configs.getConfig("mail_config")).thenReturn(Map.of(
                "mailEnabled", true, "smtpHost", "smtp.example.test", "smtpPort", 465,
                "smtpUsername", "support@example.test", "fromAddress", "support@example.test", "smtpPassword", ""));
        registration = (Map<String, Object>) service.getPublicSettings().get("registration");
        assertThat(registration).containsEntry("mailAvailable", true);
    }

    @Test
    void mapsExplicitCommentTrueToPublicSettings() {
        when(configs.getConfig("content_policy")).thenReturn(Map.of("allowComments", true));

        assertThat(publicContent()).containsEntry("allowComments", true);
    }

    @Test
    void mapsExplicitCommentFalseToPublicSettings() {
        when(configs.getConfig("content_policy")).thenReturn(Map.of("allowComments", false));

        assertThat(publicContent()).containsEntry("allowComments", false);
    }

    @Test
    void mapsMissingCommentSettingToFalse() {
        when(configs.getConfig("content_policy")).thenReturn(Collections.emptyMap());

        assertThat(publicContent()).containsEntry("allowComments", false);
    }

    @Test
    void mapsStringCommentSettingToFalse() {
        when(configs.getConfig("content_policy")).thenReturn(Map.of("allowComments", "true"));

        assertThat(publicContent()).containsEntry("allowComments", false);
    }

    @Test
    void mapsNumericCommentSettingToFalse() {
        when(configs.getConfig("content_policy")).thenReturn(Map.of("allowComments", 1));

        assertThat(publicContent()).containsEntry("allowComments", false);
    }

    @Test
    void mapsNullCommentSettingToFalse() {
        Map<String, Object> contentPolicy = new HashMap<>();
        contentPolicy.put("allowComments", null);
        when(configs.getConfig("content_policy")).thenReturn(contentPolicy);

        assertThat(publicContent()).containsEntry("allowComments", false);
    }

    @Test
    @SuppressWarnings("unchecked")
    void publishesGovernanceSlicesWithoutLeakingSensitiveWordList() {
        when(configs.getConfig("user_policy")).thenReturn(Map.of(
                "allowGuestBrowse", false,
                "allowChangeUsername", false,
                "usernameMinLength", 5,
                "passwordMinLength", 10
        ));
        when(configs.getConfig("content_policy")).thenReturn(Map.of(
                "allowComments", true,
                "commentRequireReview", true,
                "sensitiveWords", "绝密敏感词表"
        ));
        when(configs.getConfig("community_policy")).thenReturn(Map.of(
                "allowNewThreads", false,
                "threadRequireReview", true,
                "allowGuestView", false,
                "dailyPostLimit", 10,
                "minLevelToPost", 2
        ));
        when(configs.getConfig("feature_modules")).thenReturn(Map.of("market", true));
        when(configs.getConfig("mall_policy")).thenReturn(Map.of("mallEnabled", false));

        var runtime = new RuntimeSettingsProviderImpl(configs, mock(SystemConfigurationSecrets.class));
        Map<String, Object> published = new SystemSettingsService(configs, runtime).getPublicSettings();
        Map<String, Object> registration = (Map<String, Object>) published.get("registration");
        Map<String, Object> content = (Map<String, Object>) published.get("content");
        Map<String, Object> community = (Map<String, Object>) published.get("community");
        Map<String, Object> modules = (Map<String, Object>) published.get("modules");

        assertThat(registration)
                .containsEntry("allowGuestBrowse", false)
                .containsEntry("allowChangeUsername", false)
                .containsEntry("usernameMinLength", 5)
                .containsEntry("passwordMinLength", 10);
        assertThat(content)
                .containsEntry("commentRequireReview", true)
                .doesNotContainKey("sensitiveWords");
        assertThat(community)
                .containsEntry("allowNewThreads", false)
                .containsEntry("threadRequireReview", true)
                .containsEntry("allowGuestView", false)
                .containsEntry("dailyPostLimit", 10)
                .containsEntry("minLevelToPost", 2);
        assertThat(modules).containsEntry("market", false);
        assertThat(published).containsEntry("allowPointsPayment", true);
    }

    @Test
    void publishesMallAllowPointsPaymentFlag() {
        when(configs.getConfig("mall_policy")).thenReturn(Map.of("allowPointsPayment", false));
        var runtime = new RuntimeSettingsProviderImpl(configs, mock(SystemConfigurationSecrets.class));

        assertThat(new SystemSettingsService(configs, runtime).getPublicSettings())
                .containsEntry("allowPointsPayment", false);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> publicContent() {
        return (Map<String, Object>) service.getPublicSettings().get("content");
    }
}
