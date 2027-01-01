package com.eypasoft.euframe.system.service;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.common.utils.SensitiveWordMatcher;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

@Service
public class RuntimeSettingsProviderImpl implements RuntimeSettingsProvider {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(RuntimeSettingsProviderImpl.class);

    private static final DownloadPolicy DEFAULT_DOWNLOAD_POLICY = new DownloadPolicy(
            true,
            new DownloadPolicy.Tier(20, 200),
            new DownloadPolicy.Tier(60, 600),
            400,
            DownloadLinkHosts.DEFAULTS
    );

    private final SysConfigService configs;
    private final SystemConfigurationSecrets secrets;
    private final boolean defaultForumReviewBeforePublish;
    private final AtomicReference<CachedMatcher> matcherCache =
            new AtomicReference<>(new CachedMatcher("", SensitiveWordMatcher.EMPTY));

    public RuntimeSettingsProviderImpl(SysConfigService configs, SystemConfigurationSecrets secrets) {
        this(configs, secrets, false);
    }

    @Autowired
    public RuntimeSettingsProviderImpl(
            SysConfigService configs,
            SystemConfigurationSecrets secrets,
            @Value("${app.forum.review-before-publish:false}") boolean defaultForumReviewBeforePublish
    ) {
        this.configs = configs;
        this.secrets = secrets;
        this.defaultForumReviewBeforePublish = defaultForumReviewBeforePublish;
    }

    @Override
    public boolean allowRegistration() {
        return bool("user_policy", "allowRegistration", true);
    }

    @Override
    public boolean requireEmailVerification() {
        return bool("user_policy", "requireEmailVerification", false);
    }

    @Override
    public boolean allowGuestBrowse() {
        return bool("user_policy", "allowGuestBrowse", true);
    }

    @Override
    public boolean allowChangeUsername() {
        return bool("user_policy", "allowChangeUsername", true);
    }

    @Override
    public String defaultRole() {
        String configured = str("user_policy", "defaultRole", "USER").strip();
        return "EDITOR".equals(configured) ? "EDITOR" : "USER";
    }

    @Override
    public int usernameMinLength() {
        return boundedInt(configs.getConfig("user_policy"), "usernameMinLength", 3, 20, 3);
    }

    @Override
    public int passwordMinLength() {
        return boundedInt(configs.getConfig("user_policy"), "passwordMinLength", 6, 32, 8);
    }

    @Override
    public String siteName() {
        String name = str("site_basic", "siteName", "EUFrame").trim();
        return name.isEmpty() ? "EUFrame" : name;
    }

    @Override
    public String logoUrl() {
        return str("site_basic", "logoUrl", "").trim();
    }

    @Override
    public String faviconUrl() {
        return str("site_basic", "faviconUrl", "").trim();
    }

    @Override
    public String defaultAvatarUrl() {
        return str("user_policy", "defaultAvatarUrl", "");
    }

    @Override
    public boolean enableProfileRace() {
        return bool("user_policy", "enableProfileRace", true);
    }

    /**
     * 评论属于写操作策略，配置缺失、类型非法或读取失败时默认拒绝。
     */
    @Override
    public boolean allowComments() {
        try {
            Map<String, Object> contentPolicy = configs.getConfig("content_policy");
            return contentPolicy != null && Boolean.TRUE.equals(contentPolicy.get("allowComments"));
        } catch (RuntimeException e) {
            return false;
        }
    }

    @Override
    public boolean commentRequireReview() {
        return bool("content_policy", "commentRequireReview", false);
    }

    @Override
    public boolean allowDanmaku() {
        return bool("content_policy", "allowDanmaku", true);
    }

    @Override
    public boolean requireReviewBeforePublish() {
        return bool("content_policy", "requireReviewBeforePublish", true);
    }

    @Override
    public SensitiveWordMatcher sensitiveWordMatcher() {
        String raw = str("content_policy", "sensitiveWords", "");
        CachedMatcher cached = matcherCache.get();
        if (Objects.equals(cached.rawSource(), raw)) {
            return cached.matcher();
        }
        SensitiveWordMatcher compiled = SensitiveWordMatcher.compile(raw);
        matcherCache.set(new CachedMatcher(raw, compiled));
        return compiled;
    }

    @Override
    public CommunityPolicy communityPolicy() {
        try {
            Map<String, Object> c = configs.getConfig("community_policy");
            if (c == null || c.isEmpty()) {
                return new CommunityPolicy(true, defaultForumReviewBeforePublish, true, 0, 0);
            }
            return new CommunityPolicy(
                    ConfigMapValues.booleanValue(c, "allowNewThreads", true),
                    ConfigMapValues.booleanValue(c, "threadRequireReview", defaultForumReviewBeforePublish),
                    ConfigMapValues.booleanValue(c, "allowGuestView", true),
                    boundedInt(c, "dailyPostLimit", 0, 10_000, 0),
                    boundedInt(c, "minLevelToPost", 0, 100, 0)
            );
        } catch (RuntimeException e) {
            throw policyUnavailable("community_policy", e);
        }
    }

    @Override
    public FeatureModules featureModules() {
        try {
            Map<String, Object> c = configs.getConfig("feature_modules");
            boolean marketModule = c == null || ConfigMapValues.booleanValue(c, "market", true);
            boolean mallPolicyEnabled = bool("mall_policy", "mallEnabled", true);
            if (c == null || c.isEmpty()) {
                return new FeatureModules(true, true, true, true, true, true, mallPolicyEnabled, true,
                        true, true, true, true, true, true);
            }
            return new FeatureModules(
                    ConfigMapValues.booleanValue(c, "video", true),
                    ConfigMapValues.booleanValue(c, "music", true),
                    ConfigMapValues.booleanValue(c, "gallery", true),
                    ConfigMapValues.booleanValue(c, "literature", true),
                    ConfigMapValues.booleanValue(c, "games", true),
                    ConfigMapValues.booleanValue(c, "community", true),
                    marketModule && mallPolicyEnabled,
                    ConfigMapValues.booleanValue(c, "search", true),
                    ConfigMapValues.booleanValue(c, "mascot", true),
                    ConfigMapValues.booleanValue(c, "checkin", true),
                    ConfigMapValues.booleanValue(c, "contentPass", true),
                    ConfigMapValues.booleanValue(c, "decorations", true),
                    ConfigMapValues.booleanValue(c, "userTheme", true),
                    ConfigMapValues.booleanValue(c, "messages", true)
            );
        } catch (RuntimeException e) {
            throw policyUnavailable("feature_modules", e);
        }
    }

    @Override
    public MaintenanceSettings maintenance() {
        try {
            Map<String, Object> c = configs.getConfig("announcement");
            if (c == null || c.isEmpty()) {
                return MaintenanceSettings.DISABLED;
            }
            return new MaintenanceSettings(
                    ConfigMapValues.booleanValue(c, "maintenanceMode", false),
                    ConfigMapValues.stringValue(c, "maintenanceNotice", "")
            );
        } catch (RuntimeException e) {
            throw policyUnavailable("announcement", e);
        }
    }

    @Override
    public boolean mallEnabled() {
        return bool("mall_policy", "mallEnabled", true) && bool("feature_modules", "market", true);
    }

    @Override
    public boolean allowPointsPayment() {
        return bool("mall_policy", "allowPointsPayment", true);
    }

    @Override
    public boolean requireProductReview() {
        return bool("mall_policy", "requireProductReview", true);
    }

    @Override
    public BigDecimal minWithdrawAmount() {
        BigDecimal fallback = BigDecimal.valueOf(100);
        Object v = configs.getConfig("mall_policy").get("minWithdrawAmount");
        if (v == null) return fallback;
        try {
            BigDecimal parsed = new BigDecimal(String.valueOf(v).trim());
            return parsed.signum() > 0 ? parsed : fallback;
        } catch (NumberFormatException invalid) {
            return fallback;
        }
    }

    @Override
    public QqOAuthSettings qqOAuth() {
        Map<String, Object> c = configs.getConfig("oauth_config");
        String redirectUri = ConfigMapValues.stringValue(c, "qqRedirectUri", "").strip();
        if (redirectUri.isEmpty()) {
            redirectUri = siteOrigin().map(origin -> origin + "/oauth/qq/callback").orElse("");
        }
        return new QqOAuthSettings(
                ConfigMapValues.booleanValue(c, "qqEnabled", false),
                ConfigMapValues.stringValue(c, "qqAppId", ""),
                secrets.read("oauth_config", "qqAppKey"),
                redirectUri
        );
    }

    @Override
    public String siteUrl() {
        return str("site_basic", "siteUrl", "");
    }

    @Override
    public EpaySettings epay() {
        Map<String, Object> c = configs.getConfig("mall_payment");
        Map<String, String> epaySecrets = secrets.readGroup("mall_payment");
        return new EpaySettings(
                ConfigMapValues.booleanValue(c, "epayEnabled", false),
                ConfigMapValues.stringValue(c, "epayGateway", ""),
                ConfigMapValues.stringValue(c, "epayPid", ""),
                epaySecrets.getOrDefault("epayMerchantPrivateKey", ""),
                epaySecrets.getOrDefault("epayPlatformPublicKey", ""),
                ConfigMapValues.booleanValue(c, "epayAlipayEnabled", false),
                ConfigMapValues.booleanValue(c, "epayWechatEnabled", false)
        );
    }

    @Override
    public java.util.List<String> epayFormOrigins() {
        Map<String, Object> c = configs.getConfig("mall_payment");
        if (!ConfigMapValues.booleanValue(c, "epayEnabled", false)) {
            return java.util.List.of();
        }
        String gateway = ConfigMapValues.stringValue(c, "epayGateway", "");
        String pid = ConfigMapValues.stringValue(c, "epayPid", "");
        if (!EpaySettings.isSecureGateway(gateway) || pid.isBlank()) {
            return java.util.List.of();
        }
        if (!secrets.hasConfiguredSecrets("mall_payment",
                java.util.Set.of("epayMerchantPrivateKey", "epayPlatformPublicKey"))) {
            return java.util.List.of();
        }
        return java.util.List.of(java.net.URI.create(gateway.strip()).resolve("/").toString().replaceFirst("/$", ""));
    }

    @Override
    public DownloadPolicy downloadPolicy() {
        try {
            Map<String, Object> c = configs.getConfig("download_policy");
            if (c == null) return DEFAULT_DOWNLOAD_POLICY;
            DownloadPolicy.Tier standard = new DownloadPolicy.Tier(
                    positiveInt(c, "userPerMinute", DEFAULT_DOWNLOAD_POLICY.standard().perMinute()),
                    positiveInt(c, "userPerHour", DEFAULT_DOWNLOAD_POLICY.standard().perHour()));
            DownloadPolicy.Tier pass = new DownloadPolicy.Tier(
                    positiveInt(c, "passPerMinute", DEFAULT_DOWNLOAD_POLICY.pass().perMinute()),
                    positiveInt(c, "passPerHour", DEFAULT_DOWNLOAD_POLICY.pass().perHour()));
            DownloadPolicy.Tier previewStandard = new DownloadPolicy.Tier(
                    boundedInt(c, "previewUserPerMinute", 0, 1_000_000, DEFAULT_DOWNLOAD_POLICY.previewStandard().perMinute()),
                    boundedInt(c, "previewUserPerHour", 0, 1_000_000, DEFAULT_DOWNLOAD_POLICY.previewStandard().perHour()));
            DownloadPolicy.Tier previewPass = new DownloadPolicy.Tier(
                    boundedInt(c, "previewPassPerMinute", 0, 1_000_000, DEFAULT_DOWNLOAD_POLICY.previewPass().perMinute()),
                    boundedInt(c, "previewPassPerHour", 0, 1_000_000, DEFAULT_DOWNLOAD_POLICY.previewPass().perHour()));
            return new DownloadPolicy(
                    ConfigMapValues.booleanValue(c, "requireLogin", DEFAULT_DOWNLOAD_POLICY.requireLogin()),
                    standard,
                    pass,
                    positiveInt(c, "ipPerHour", DEFAULT_DOWNLOAD_POLICY.ipPerHour()),
                    previewStandard,
                    previewPass,
                    boundedInt(c, "previewIpPerHour", 0, 1_000_000, DEFAULT_DOWNLOAD_POLICY.previewIpPerHour()),
                    linkHosts(c));
        } catch (RuntimeException e) {
            return DEFAULT_DOWNLOAD_POLICY;
        }
    }

    @Override
    public com.eypasoft.euframe.common.model.UploadPolicy uploadPolicy() {
        try {
            return UploadPolicySettings.read(configs.getConfig(UploadPolicySettings.CONFIG_KEY));
        } catch (RuntimeException failure) {
            throw new BusinessException(503, "upload.policy_unavailable", "上传规则暂不可用，请稍后重试");
        }
    }

    private static java.util.List<String> linkHosts(Map<String, Object> c) {
        Object value = c.get("linkHosts");
        try {
            return DownloadLinkHosts.parse(value == null ? null : String.valueOf(value));
        } catch (IllegalArgumentException invalid) {
            return DownloadLinkHosts.DEFAULTS;
        }
    }

    private static BusinessException policyUnavailable(String key, RuntimeException failure) {
        LOG.warn("Runtime access policy unavailable key={} cause={}", key, failure.getClass().getSimpleName());
        return new BusinessException(503, "system.policy_unavailable", "站点访问规则暂时不可用，请稍后重试");
    }

    private static int positiveInt(Map<String, Object> c, String key, int def) {
        return boundedInt(c, key, 1, Integer.MAX_VALUE, def);
    }

    private static int boundedInt(Map<String, Object> c, String key, int min, int max, int def) {
        if (c == null) return def;
        Object v = c.get(key);
        if (v == null) return def;
        int parsed;
        if (v instanceof Number n) {
            parsed = n.intValue();
        } else {
            try {
                parsed = Integer.parseInt(String.valueOf(v).trim());
            } catch (NumberFormatException e) {
                return def;
            }
        }
        return (parsed >= min && parsed <= max) ? parsed : def;
    }

    private boolean bool(String group, String key, boolean def) {
        return ConfigMapValues.booleanValue(configs.getConfig(group), key, def);
    }

    private String str(String group, String key, String def) {
        return ConfigMapValues.stringValue(configs.getConfig(group), key, def);
    }

    private record CachedMatcher(String rawSource, SensitiveWordMatcher matcher) {
    }
}
