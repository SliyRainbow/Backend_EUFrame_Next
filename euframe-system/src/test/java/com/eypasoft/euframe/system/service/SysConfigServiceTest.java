package com.eypasoft.euframe.system.service;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.system.entity.SysConfig;
import com.eypasoft.euframe.system.repository.SysConfigRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SysConfigServiceTest {

    private SysConfigRepository repository;
    private SystemConfigurationSecrets secrets;
    private SysConfigService service;

    @BeforeEach
    void setUp() {
        repository = mock(SysConfigRepository.class);
        var cipher = new ConfigurationSecretCipher("MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
                new org.springframework.mock.env.MockEnvironment(), new com.fasterxml.jackson.databind.ObjectMapper());
        secrets = new SystemConfigurationSecrets(repository, cipher, mock(org.springframework.transaction.PlatformTransactionManager.class));
        service = new SysConfigService(repository, secrets);
    }

    @Test
    void rsaPaymentKeysAreValidatedSealedAndNeverReturnedInConfiguration() throws Exception {
        var generator = java.security.KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        var merchant = generator.generateKeyPair();
        var platform = generator.generateKeyPair();
        String privateKey = java.util.Base64.getEncoder().encodeToString(merchant.getPrivate().getEncoded());
        String publicKey = java.util.Base64.getEncoder().encodeToString(platform.getPublic().getEncoded());
        assertThrows(BusinessException.class, () -> service.saveConfig("mall_payment", null,
                Map.of("epayMerchantPrivateKey", "not-a-key"), null));
        service.saveConfig("mall_payment", null, Map.of("epayMerchantPrivateKey", privateKey,
                "epayPlatformPublicKey", publicKey, "epayAlipayEnabled", true), null);
        var saved = org.mockito.ArgumentCaptor.forClass(SysConfig.class);
        verify(repository).save(saved.capture());
        SysConfig stored = saved.getValue();
        assertEquals("", stored.getConfigValue().get("epayMerchantPrivateKey"));
        assertEquals("", stored.getConfigValue().get("epayPlatformPublicKey"));
        org.junit.jupiter.api.Assertions.assertFalse(stored.getEncryptedSecrets().contains(privateKey));
        assertEquals(privateKey, secrets.secret(stored, "epayMerchantPrivateKey"));
        assertEquals(publicKey, secrets.secret(stored, "epayPlatformPublicKey"));
        assertThrows(BusinessException.class, () -> service.saveConfig("mall_payment", null, Map.of("epayKey", "retired"), null));
    }

    @Test
    void savesOrderedRechargeShortcutsAndCanClearThemIndependentlyOfPaymentCredentials() {
        var stored = new SysConfig();
        stored.setConfigKey("mall_payment");
        stored.setConfigValue(new HashMap<>(Map.of("epayPid", "merchant")));
        when(repository.findByIdForUpdate("mall_payment")).thenReturn(Optional.of(stored));
        service.saveConfig("mall_payment", null, Map.of("rechargePresetAmounts", List.of("50.00", "0.01"),
                "rechargeNotice", "  第一行\n第二行  "), null);
        assertEquals(List.of("50", "0.01"), stored.getConfigValue().get("rechargePresetAmounts"));
        assertEquals("第一行\n第二行", stored.getConfigValue().get("rechargeNotice"));
        service.saveConfig("mall_payment", null, Map.of("rechargePresetAmounts", List.of()), null);
        assertEquals(List.of(), stored.getConfigValue().get("rechargePresetAmounts"));
        assertEquals("第一行\n第二行", stored.getConfigValue().get("rechargeNotice"));
        assertEquals("merchant", stored.getConfigValue().get("epayPid"));
    }

    @Test
    void rejectsInvalidRechargePresentationBeforePersistence() {
        for (Object invalid : List.of("10,20", List.of(10), List.of("0"), List.of("-1"), List.of("0.001"),
                List.of("50000.01"), List.of("1e2"), List.of("10.0", "10.00"),
                java.util.Collections.nCopies(13, "1"))) {
            assertThrows(BusinessException.class, () -> service.saveConfig("mall_payment", null,
                    Map.of("rechargePresetAmounts", invalid), null));
        }
        for (Object invalid : List.of(false, "x".repeat(501))) {
            assertThrows(BusinessException.class, () -> service.saveConfig("mall_payment", null, Map.of("rechargeNotice", invalid), null));
        }
        org.mockito.Mockito.verifyNoInteractions(repository);
    }

    @Test
    void rejectsUnknownConfigAndFieldsWithReadableMessages() {
        BusinessException unknownConfig = assertThrows(BusinessException.class,
                () -> service.saveConfig("unknown", null, Map.of(), null));
        assertEquals("不支持的配置项", unknownConfig.getMessage());

        BusinessException unknownField = assertThrows(BusinessException.class,
                () -> service.saveConfig("oauth_config", null, Map.of("secret", "x"), null));
        assertEquals("配置包含未知字段", unknownField.getMessage());
    }

    @Test
    void savesStructuredQuotesAndKeepsTheLibraryWhenOnlyTheSwitchChanges() {
        SysConfig stored = new SysConfig();
        stored.setConfigKey(SiteQuotesSettings.CONFIG_KEY);
        stored.setConfigValue(new HashMap<>());
        when(repository.findByIdForUpdate(SiteQuotesSettings.CONFIG_KEY)).thenReturn(Optional.of(stored));
        service.saveConfig(SiteQuotesSettings.CONFIG_KEY, "底栏一言", Map.of("enabled", true,
                "entries", List.of(Map.of("text", "  故事还在继续。  ", "source", "  出处  "))), null);
        assertEquals(List.of(Map.of("text", "故事还在继续。", "source", "出处")), stored.getConfigValue().get("entries"));
        service.saveConfig(SiteQuotesSettings.CONFIG_KEY, null, Map.of("enabled", false), null);
        assertEquals(false, stored.getConfigValue().get("enabled"));
        assertEquals(1, ((List<?>) stored.getConfigValue().get("entries")).size());
    }

    @Test
    void rejectsInvalidQuoteLibrariesBeforeChangingTheStoredConfiguration() {
        SysConfig stored = new SysConfig();
        stored.setConfigKey(SiteQuotesSettings.CONFIG_KEY);
        Map<String, Object> original = Map.of("enabled", true, "entries", List.of(Map.of("text", "原有句子")));
        stored.setConfigValue(original);
        when(repository.findByIdForUpdate(SiteQuotesSettings.CONFIG_KEY)).thenReturn(Optional.of(stored));
        for (Object invalid : List.of("text", List.of(Map.of("text", " ")), List.of(Map.of("text", "x".repeat(201))),
                List.of(Map.of("text", "句子", "source", "x".repeat(81))), List.of(Map.of("text", "句子", "url", "https://example.test")),
                List.of(Map.of("text", "重复"), Map.of("text", " 重复 ")),
                java.util.stream.IntStream.range(0, 201).mapToObj(i -> Map.of("text", "句子" + i)).toList())) {
            assertThrows(BusinessException.class, () -> service.saveConfig(SiteQuotesSettings.CONFIG_KEY, null, Map.of("entries", invalid), null));
            assertEquals(original, stored.getConfigValue());
        }
        assertThrows(BusinessException.class, () -> service.saveConfig(SiteQuotesSettings.CONFIG_KEY, null, Map.of("enabled", "true"), null));
        org.mockito.Mockito.verify(repository, org.mockito.Mockito.never()).save(any());
    }

    /** 上传限制搬到了 upload_policy；内容策略里那两个只做展示的旧字段不再收，库里的旧值随下次保存清掉 */
    @Test
    void theMallPolicyKeepsOnlyFieldsTheShopActuallyUses() {
        Map<String, Object> policy = new HashMap<>(Map.of("mallEnabled", true, "allowPointsPayment", true,
                "requireProductReview", true, "minWithdrawAmount", 50));
        assertDoesNotThrow(() -> service.saveConfig("mall_policy", "商城", policy, null));

        // 货币符号、积分兑换比例、全站运费已退役
        for (String retired : List.of("currencySymbol", "pointsPerCurrency", "shippingFee")) {
            Map<String, Object> withRetired = new HashMap<>(policy);
            withRetired.put(retired, retired.equals("currencySymbol") ? "¥" : 10);
            assertEquals("配置包含未知字段", assertThrows(BusinessException.class,
                    () -> service.saveConfig("mall_policy", "商城", withRetired, null)).getMessage());
        }
    }

    @Test
    void theMinimumWithdrawalIsAPositiveAmountInCents() {
        for (Object accepted : List.of(100, 0.01, 99.5, 100000)) {
            assertDoesNotThrow(() -> service.saveConfig("mall_policy", "商城",
                    new HashMap<>(Map.of("minWithdrawAmount", accepted)), null), String.valueOf(accepted));
        }
        for (Object rejected : List.of(0, -1, 0.001, 100000.01, "100", Double.NaN)) {
            BusinessException invalid = assertThrows(BusinessException.class, () -> service.saveConfig("mall_policy",
                    "商城", new HashMap<>(Map.of("minWithdrawAmount", rejected)), null), String.valueOf(rejected));
            assertTrue(invalid.getMessage().contains("最低提现额"), invalid.getMessage());
        }
    }

    @Test
    void retiresTheDisplayOnlyUploadFieldsOfTheContentPolicy() {
        SysConfig stored = new SysConfig();
        stored.setConfigKey("content_policy");
        stored.setConfigValue(new HashMap<>(Map.of("allowComments", false, "maxUploadSizeMb", 1024, "allowedFileTypes", "mp4,pdf")));
        when(repository.findByIdForUpdate("content_policy")).thenReturn(Optional.of(stored));

        BusinessException retired = assertThrows(BusinessException.class, () -> service.saveConfig("content_policy", null,
                Map.of("allowedFileTypes", "mp4"), null));
        service.saveConfig("content_policy", null, Map.of("allowComments", true), null);

        assertEquals("配置包含未知字段", retired.getMessage());
        verify(repository).save(org.mockito.ArgumentMatchers.argThat(config ->
                Map.of("allowComments", true).equals(config.getConfigValue())));
    }

    @Test
    void storesUploadRulesNormalizedToTheCatalog() {
        service.saveConfig("upload_policy", null, Map.of(
                "extensionMode", " allowlist ", "extensions", List.of("PNG", ".jpg", "png"),
                "imageMaxSizeMb", 30), null);

        verify(repository).save(org.mockito.ArgumentMatchers.argThat(config ->
                "upload_policy".equals(config.getConfigKey())
                        && "ALLOWLIST".equals(config.getConfigValue().get("extensionMode"))
                        && List.of("jpg", "png").equals(config.getConfigValue().get("extensions"))
                        && Long.valueOf(30).equals(config.getConfigValue().get("imageMaxSizeMb"))
                        && !config.getConfigValue().containsKey("imageExtensions")));
    }

    @Test
    void rejectsUploadRulesOutsideTheCatalogOrLimits() {
        BusinessException format = assertThrows(BusinessException.class, () -> service.saveConfig("upload_policy", null,
                Map.of("extensions", List.of("png", "svg", "html")), null));
        BusinessException size = assertThrows(BusinessException.class, () -> service.saveConfig("upload_policy", null,
                Map.of("archiveMaxSizeMb", 20481), null));
        BusinessException shape = assertThrows(BusinessException.class, () -> service.saveConfig("upload_policy", null,
                Map.of("extensions", "mp4,webm"), null));

        assertEquals("全局格式名单无效：svg、html", format.getMessage());
        assertEquals("游戏资源的大小上限应在 1 到 20480 MB 之间", size.getMessage());
        assertEquals("全局格式名单无效：格式必须是扩展名列表", shape.getMessage());
        verify(repository, org.mockito.Mockito.never()).save(any());
    }

    @Test
    void rejectsExplicitNullUploadRulesRatherThanSavingAnInvalidPolicy() {
        for (String field : List.of("extensionMode", "extensions", "imageMaxSizeMb")) {
            Map<String, Object> value = new HashMap<>();
            value.put(field, null);
            assertThrows(BusinessException.class, () -> service.saveConfig("upload_policy", null, value, null));
        }
        verify(repository, org.mockito.Mockito.never()).save(any());
    }

    @Test
    void storesAGlobalBlocklistWithoutMistakingBlockedFormatsForAllowedOnes() {
        service.saveConfig("upload_policy", null, Map.of(
                "extensionMode", "blocklist", "extensions", List.of(".APK", "apk"),
                "imageMaxSizeMb", 1024, "videoMaxSizeMb", 5120, "audioMaxSizeMb", 2048, "archiveMaxSizeMb", 10240), null);
        verify(repository).save(org.mockito.ArgumentMatchers.argThat(config ->
                "BLOCKLIST".equals(config.getConfigValue().get("extensionMode"))
                        && List.of("apk").equals(config.getConfigValue().get("extensions"))
                        && Long.valueOf(1024).equals(config.getConfigValue().get("imageMaxSizeMb"))));
    }

    @Test
    void refusesInvalidModesAndRetiredIndependentSettings() {
        for (Map<String, Object> invalid : List.<Map<String, Object>>of(
                Map.of("extensionMode", "anything"), Map.of("extensionMode", true),
                Map.of("imageExtensions", List.of("png")), Map.of("siteImageMaxSizeMb", 5))) {
            assertThrows(BusinessException.class, () -> service.saveConfig("upload_policy", null, invalid, null));
        }
        verify(repository, org.mockito.Mockito.never()).save(any());
    }

    @Test
    void presentsLegacySettingsAsOneGlobalPolicyWithoutMutatingTheStoredEntity() {
        SysConfig existing = new SysConfig();
        existing.setConfigKey("upload_policy");
        Map<String, Object> legacy = Map.of("imageExtensions", List.of("png"),
                "archiveExtensions", List.of("zip"), "imageMaxSizeMb", 25, "siteImageMaxSizeMb", 5);
        existing.setConfigValue(legacy);
        when(repository.findById("upload_policy")).thenReturn(Optional.of(existing));

        Map<String, Object> shown = service.getMaskedConfig("upload_policy").configValue();

        assertEquals("ALLOWLIST", shown.get("extensionMode"));
        assertTrue(((List<?>) shown.get("extensions")).contains("png"));
        assertTrue(!((List<?>) shown.get("extensions")).contains("jpg"));
        assertTrue(!((List<?>) shown.get("extensions")).contains("apk"));
        assertEquals(5L, shown.get("imageMaxSizeMb"));
        assertEquals(legacy, existing.getConfigValue());
        verify(repository, org.mockito.Mockito.never()).save(any());
    }

    @Test
    void patchesLegacyConfigurationUnderTheRowLockAndRetiresItsSeparateFields() {
        SysConfig existing = new SysConfig();
        existing.setConfigKey("upload_policy");
        existing.setConfigValue(Map.of("imageExtensions", List.of("png"),
                "imageMaxSizeMb", 25, "siteImageMaxSizeMb", 5));
        when(repository.findByIdForUpdate("upload_policy")).thenReturn(Optional.of(existing));

        service.saveConfig("upload_policy", null, Map.of("videoMaxSizeMb", 5120), null);

        assertEquals("ALLOWLIST", existing.getConfigValue().get("extensionMode"));
        assertEquals(5L, existing.getConfigValue().get("imageMaxSizeMb"));
        assertEquals(5120L, existing.getConfigValue().get("videoMaxSizeMb"));
        assertTrue(!existing.getConfigValue().containsKey("imageExtensions"));
        assertTrue(!existing.getConfigValue().containsKey("siteImageMaxSizeMb"));
        verify(repository).save(existing);
    }

    @Test
    void acceptsTwoTierDownloadPolicyAndNormalizesLegacyZeroDownloadLimitsForEditing() {
        when(repository.findById("download_policy")).thenReturn(Optional.empty());

        assertDoesNotThrow(() -> service.saveConfig("download_policy", null, new HashMap<>(Map.ofEntries(
                Map.entry("requireLogin", true),
                Map.entry("userPerMinute", 20),
                Map.entry("userPerHour", 200),
                Map.entry("passPerMinute", 60),
                Map.entry("passPerHour", 600),
                Map.entry("ipPerHour", 400),
                Map.entry("previewUserPerMinute", 0),
                Map.entry("previewUserPerHour", 1200),
                Map.entry("previewPassPerMinute", 300),
                Map.entry("previewPassPerHour", 3000),
                Map.entry("previewIpPerHour", 0)
        )), null));

        verify(repository).save(org.mockito.ArgumentMatchers.argThat(config ->
                "download_policy".equals(config.getConfigKey())
                        && Boolean.TRUE.equals(config.getConfigValue().get("requireLogin"))
                        && config.getConfigValue().get("passPerHour").equals(600)
                        && config.getConfigValue().get("previewUserPerMinute").equals(0)));

        SysConfig legacy = new SysConfig();
        legacy.setConfigKey("download_policy");
        legacy.setConfigValue(Map.of("requireLogin", true, "userPerMinute", 0, "userPerHour", 0,
                "passPerMinute", 0, "passPerHour", 0, "ipPerHour", 0));
        when(repository.findById("download_policy")).thenReturn(Optional.of(legacy));
        Map<String, Object> view = service.getMaskedConfig("download_policy").configValue();
        assertEquals(20, view.get("userPerMinute"));
        assertEquals(200, view.get("userPerHour"));
        assertEquals(60, view.get("passPerMinute"));
        assertEquals(600, view.get("passPerHour"));
        assertEquals(400, view.get("ipPerHour"));
    }

    @Test
    void validatesEveryDownloadLinkHostBeforeSaving() {
        when(repository.findById("download_policy")).thenReturn(Optional.empty());
        assertDoesNotThrow(() -> service.saveConfig("download_policy", null,
                new HashMap<>(Map.of("linkHosts", "pan.baidu.com\nalipan.com")), null));

        BusinessException invalid = assertThrows(BusinessException.class, () -> service.saveConfig("download_policy", null,
                Map.of("linkHosts", "pan.baidu.com\nexample dot com"), null));
        assertTrue(invalid.getMessage().contains("网盘域名格式不正确"));
        assertThrows(BusinessException.class, () -> service.saveConfig("download_policy", null,
                Map.of("linkHosts", List.of("pan.baidu.com")), null));
    }

    @Test
    void rejectsNonBooleanRequireLoginSwitch() {
        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.saveConfig("download_policy", null, Map.of("requireLogin", "true"), null));
        assertEquals("开关字段必须为布尔值", exception.getMessage());
    }

    @Test
    void stillRejectsNonBooleanSwitchValues() {
        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.saveConfig("content_policy", null, Map.of("allowComments", "true"), null));
        assertEquals("开关字段必须为布尔值", exception.getMessage());
    }

    @Test
    void preservesMaskedQqSecret() {
        SysConfig existing = new SysConfig();
        existing.setConfigKey("oauth_config");
        existing.setConfigValue(new HashMap<>(Map.of("qqAppKey", "saved")));
        when(repository.findByIdForUpdate("oauth_config")).thenReturn(Optional.of(existing));

        service.saveConfig("oauth_config", null, new HashMap<>(Map.of(
                "qqEnabled", true,
                "qqAppId", "id",
                "qqAppKey", "",
                "qqRedirectUri", "https://example.com/callback"
        )), null);

        assertEquals("", existing.getConfigValue().get("qqAppKey"));
        org.junit.jupiter.api.Assertions.assertFalse(existing.getEncryptedSecrets().contains("saved"));
    }

    @Test
    void patchPreservesFieldsReadUnderTheWriteLock() {
        SysConfig existing = new SysConfig();
        existing.setConfigKey("announcement");
        existing.setConfigValue(Map.of("maintenanceMode", true));
        when(repository.findByIdForUpdate("announcement")).thenReturn(Optional.of(existing));
        service.saveConfig("announcement", null, Map.of("announcementText", "new"), null);
        assertEquals(Map.of("maintenanceMode", true, "announcementText", "new"), existing.getConfigValue());
    }

    /** 查单协议把商户密钥放在请求地址里：网关只收 https；本机回环地址上的 http 不出本机，联调桩与同机代理可用 */
    @Test
    void acceptsOnlyPaymentGatewaysThatKeepTheMerchantKeyOffThePlainNetwork() {
        for (String rejected : new String[]{"http://pay.example.com", "https://user:pw@pay.example.com",
                "https://pay.example.com/?pid=1001", "https://pay.example.com/#submit", "ftp://pay.example.com",
                "http://127.0.0.2.example.com"}) {
            assertTrue(assertThrows(BusinessException.class, () -> service.saveConfig("mall_payment", null,
                    Map.of("epayGateway", rejected), null)).getMessage().startsWith("支付网关必须是 https 地址"), rejected);
        }
        verify(repository, org.mockito.Mockito.never()).save(any());

        when(repository.findByIdForUpdate("mall_payment")).thenReturn(Optional.empty());
        for (String accepted : new String[]{"https://pay.example.com/", "http://127.0.0.1:8090", "http://localhost/epay"}) {
            assertDoesNotThrow(() -> service.saveConfig("mall_payment", null, Map.of("epayGateway", accepted), null),
                    accepted);
        }
    }

    @Test
    void validatesMailFieldsThatGoIntoTheConnectionOrTheHeaders() {
        assertEquals("SMTP 端口必须是 1 至 65535 的整数", assertThrows(BusinessException.class,
                () -> service.saveConfig("mail_config", null, Map.of("smtpPort", 70000), null)).getMessage());
        assertEquals("加密方式无效", assertThrows(BusinessException.class,
                () -> service.saveConfig("mail_config", null, Map.of("smtpSecurity", "TLS"), null)).getMessage());
        assertEquals("发件人名称与标题前缀不能换行", assertThrows(BusinessException.class,
                () -> service.saveConfig("mail_config", null, Map.of("subjectPrefix", "[站]\r\nBcc: x@example.test"), null)).getMessage());
        assertEquals("发件人邮箱格式不正确", assertThrows(BusinessException.class,
                () -> service.saveConfig("mail_config", null, Map.of("fromAddress", "support"), null)).getMessage());
        assertEquals("开关字段必须为布尔值", assertThrows(BusinessException.class,
                () -> service.saveConfig("mail_config", null, Map.of("smtpAuth", "yes"), null)).getMessage());
        // 旧版表单里只做了展示的 useSsl 已经换成三种加密方式
        assertEquals("配置包含未知字段", assertThrows(BusinessException.class,
                () -> service.saveConfig("mail_config", null, Map.of("useSsl", true), null)).getMessage());
        verify(repository, org.mockito.Mockito.never()).save(any());
    }

    @Test
    void storesTheSmtpPasswordEncryptedAndKeepsItWhenTheFormLeavesItBlank() {
        Map<String, Object> first = new HashMap<>(mailConfig());
        first.put("smtpPassword", "app-password");
        service.saveConfig("mail_config", null, first, null);
        var saved = org.mockito.ArgumentCaptor.forClass(SysConfig.class);
        verify(repository).save(saved.capture());
        SysConfig stored = saved.getValue();
        assertEquals("", stored.getConfigValue().get("smtpPassword"));
        org.junit.jupiter.api.Assertions.assertFalse(stored.getEncryptedSecrets().contains("app-password"));
        assertEquals("app-password", secrets.secret(stored, "smtpPassword"));

        when(repository.findByIdForUpdate("mail_config")).thenReturn(Optional.of(stored));
        Map<String, Object> resaved = new HashMap<>(mailConfig());
        resaved.put("smtpPassword", "");
        resaved.put("subjectPrefix", "[EquestriaMemory]");
        service.saveConfig("mail_config", null, resaved, null);

        assertEquals("app-password", secrets.secret(stored, "smtpPassword"));
        assertEquals("[EquestriaMemory]", stored.getConfigValue().get("subjectPrefix"));
    }

    @Test
    void emailVerificationCanOnlyBeRequiredWhileMailCanBeSent() {
        BusinessException noMail = assertThrows(BusinessException.class,
                () -> service.saveConfig("user_policy", null, Map.of("requireEmailVerification", true), null));
        assertTrue(noMail.getMessage().contains("邮件"));

        SysConfig mail = savedMail("app-password");
        when(repository.findById("mail_config")).thenReturn(Optional.of(mail));
        assertDoesNotThrow(() -> service.saveConfig("user_policy", null, Map.of("requireEmailVerification", true), null));

        // 开着注册验证时，邮件不能停，也不能把密码之类的必填项弄没
        SysConfig policy = new SysConfig();
        policy.setConfigKey("user_policy");
        policy.setConfigValue(Map.of("requireEmailVerification", true));
        when(repository.findById("user_policy")).thenReturn(Optional.of(policy));
        when(repository.findByIdForUpdate("mail_config")).thenReturn(Optional.of(mail));
        BusinessException disabling = assertThrows(BusinessException.class,
                () -> service.saveConfig("mail_config", null, Map.of("mailEnabled", false), null));
        assertTrue(disabling.getMessage().contains("用户策略"));
        assertDoesNotThrow(() -> service.saveConfig("mail_config", null, Map.of("footerText", "此信为系统邮件，请不要直接回复"), null));
    }

    @Test
    void validatesUserCommunityContentAndMaintenanceGovernanceRules() {
        assertDoesNotThrow(() -> service.saveConfig("user_policy", null, Map.of(
                "allowGuestBrowse", false,
                "allowChangeUsername", false,
                "defaultRole", "EDITOR",
                "usernameMinLength", 5,
                "passwordMinLength", 10
        ), null));

        assertThrows(BusinessException.class,
                () -> service.saveConfig("user_policy", null, Map.of("defaultRole", "ADMIN"), null));
        assertThrows(BusinessException.class,
                () -> service.saveConfig("user_policy", null, Map.of("usernameMinLength", 2), null));
        assertThrows(BusinessException.class,
                () -> service.saveConfig("user_policy", null, Map.of("usernameMinLength", 21), null));
        assertThrows(BusinessException.class,
                () -> service.saveConfig("user_policy", null, Map.of("passwordMinLength", 5), null));
        assertThrows(BusinessException.class,
                () -> service.saveConfig("user_policy", null, Map.of("passwordMinLength", 33), null));

        assertDoesNotThrow(() -> service.saveConfig("community_policy", null, Map.of(
                "allowNewThreads", true,
                "threadRequireReview", true,
                "allowGuestView", false,
                "dailyPostLimit", 20,
                "minLevelToPost", 2
        ), null));
        assertThrows(BusinessException.class,
                () -> service.saveConfig("community_policy", null, Map.of("dailyPostLimit", -1), null));
        assertThrows(BusinessException.class,
                () -> service.saveConfig("community_policy", null, Map.of("minLevelToPost", 101), null));

        assertDoesNotThrow(() -> service.saveConfig("content_policy", null, Map.of(
                "commentRequireReview", true,
                "sensitiveWords", "广告词A\n广告词B"
        ), null));
        assertThrows(BusinessException.class,
                () -> service.saveConfig("content_policy", null, Map.of("sensitiveWords", "x".repeat(65)), null));

        assertDoesNotThrow(() -> service.saveConfig("announcement", null, Map.of(
                "maintenanceMode", true,
                "maintenanceNotice", "凌晨两点例行维护"
        ), null));
        assertThrows(BusinessException.class,
                () -> service.saveConfig("announcement", null, Map.of("maintenanceNotice", "x".repeat(1001)), null));

        assertDoesNotThrow(() -> service.saveConfig("site_basic", null, Map.of(
                "logoUrl", "/logo.svg",
                "faviconUrl", "/favicon.ico",
                "homeHeroUrl", "/home/hero.png",
                "authBannerUrl", "/auth/panel.webp",
                "ogImageUrl", "/og-default.png"
        ), null));
        for (String unsafePath : List.of("/../logo.svg", "//evil.example/logo.svg", "/api/internal/logo.svg", "/logo.html")) {
            assertThrows(BusinessException.class,
                    () -> service.saveConfig("site_basic", null, Map.of("logoUrl", unsafePath), null),
                    unsafePath);
        }

        var imageAccess = mock(com.eypasoft.euframe.system.application.port.out.SystemImageAccessPort.class);
        var guardedService = new SysConfigService(repository, secrets, imageAccess);
        var storedSite = new SysConfig();
        storedSite.setConfigKey("site_basic");
        storedSite.setConfigValue(new HashMap<>(Map.of("logoUrl", "/api/v1/media/10/content")));
        when(repository.findByIdForUpdate("site_basic")).thenReturn(Optional.of(storedSite));

        guardedService.saveConfig("site_basic", null, Map.of(
                "logoUrl", "/api/v1/media/10/content",
                "homeHeroUrl", "/api/v1/media/25/content"
        ), null, 7L);

        verify(imageAccess).requireUsableImages(7L, java.util.Set.of(10L, 25L), java.util.Set.of(10L));
    }

    private static Map<String, Object> mailConfig() {
        return Map.of(
                "mailEnabled", true, "smtpHost", "smtp.example.test", "smtpPort", 465, "smtpSecurity", "SSL",
                "smtpAuth", true, "smtpUsername", "support@example.test", "fromAddress", "support@example.test",
                "fromName", "EYPA.Team");
    }

    private SysConfig savedMail(String password) {
        SysConfig entity = new SysConfig();
        entity.setConfigKey("mail_config");
        Map<String, Object> submitted = new HashMap<>(mailConfig());
        submitted.put("smtpPassword", password);
        secrets.protect(entity, submitted);
        return entity;
    }
}
