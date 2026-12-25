package com.eypasoft.euframe.system.service;

import com.eypasoft.euframe.common.model.UploadCategory;
import com.eypasoft.euframe.common.model.UploadPolicy;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider.CommunityPolicy;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider.FeatureModules;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 面向前台的公开站点设置装配服务。
 *
 * <p>仅输出经过白名单脱敏的公开策略字段，敏感凭据（如 SMTP 密码、易支付密钥、对象存储密钥及敏感词库原文）
 * 均不在公开响应中返回。</p>
 */
@Slf4j
@Service
public class SystemSettingsService {

    private final SysConfigService sysConfigService;
    private final RuntimeSettingsProvider runtimeSettings;

    public SystemSettingsService(SysConfigService sysConfigService,
                                 RuntimeSettingsProvider runtimeSettings) {
        this.sysConfigService = sysConfigService;
        this.runtimeSettings = runtimeSettings;
    }

    /**
     * 组装前台可消费的公开设置快照。
     */
    public Map<String, Object> getPublicSettings() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("site", buildSite());
        SiteQuotesSettings quotes = SiteQuotesSettings.read(sysConfigService.getConfig(SiteQuotesSettings.CONFIG_KEY));
        out.put("quotes", new SiteQuotesSettings(quotes.enabled(), quotes.enabled() ? quotes.entries() : java.util.List.of()));
        out.put("modules", buildModules());
        out.put("registration", buildRegistration());
        out.put("content", buildContent());
        out.put("community", buildCommunity());
        out.put("announcement", buildAnnouncement());
        out.put("upload", buildUpload());
        out.put("payments", Map.of("formOrigins", runtimeSettings.epayFormOrigins()));
        out.put("recharge", RechargeDisplaySettings.read(sysConfigService.getConfig("mall_payment")));
        Map<String, Object> oauthConfig = sysConfigService.getConfig("oauth_config");
        out.put("oauth", Map.of("qqEnabled", bool(oauthConfig, "qqEnabled", false)));
        return out;
    }

    private Map<String, Object> buildSite() {
        Map<String, Object> c = sysConfigService.getConfig("site_basic");
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("siteName", str(c, "siteName", "EUFrame"));
        m.put("siteUrl", str(c, "siteUrl", ""));
        m.put("logoUrl", str(c, "logoUrl", ""));
        m.put("faviconUrl", str(c, "faviconUrl", ""));
        m.put("homeHeroUrl", str(c, "homeHeroUrl", ""));
        m.put("authBannerUrl", str(c, "authBannerUrl", ""));
        m.put("ogImageUrl", str(c, "ogImageUrl", ""));
        m.put("mascotName", str(c, "mascotName", ""));
        m.put("slogan", str(c, "slogan", ""));
        m.put("description", str(c, "description", ""));
        m.put("keywords", str(c, "keywords", ""));
        m.put("icpBeian", str(c, "icpBeian", ""));
        m.put("policeBeian", str(c, "policeBeian", ""));
        m.put("copyright", str(c, "copyright", ""));
        m.put("contactEmail", str(c, "contactEmail", ""));
        return m;
    }

    private Map<String, Object> buildModules() {
        Map<String, Object> c = sysConfigService.getConfig("feature_modules");
        FeatureModules modules = FeatureModules.of(runtimeSettings);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("video", bool(c, "video", modules.video()));
        m.put("music", bool(c, "music", modules.music()));
        m.put("gallery", bool(c, "gallery", modules.gallery()));
        m.put("literature", bool(c, "literature", modules.literature()));
        m.put("games", bool(c, "games", modules.games()));
        m.put("community", bool(c, "community", modules.community()));
        m.put("market", bool(c, "market", true) && runtimeSettings.mallEnabled());
        m.put("search", bool(c, "search", modules.search()));
        m.put("mascot", bool(c, "mascot", modules.mascot()));
        m.put("checkin", bool(c, "checkin", modules.checkin()));
        m.put("contentPass", bool(c, "contentPass", modules.contentPass()));
        m.put("decorations", bool(c, "decorations", modules.decorations()));
        m.put("userTheme", bool(c, "userTheme", modules.userTheme()));
        m.put("messages", bool(c, "messages", modules.messages()));
        return m;
    }

    private Map<String, Object> buildRegistration() {
        Map<String, Object> c = sysConfigService.getConfig("user_policy");
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("allowRegistration", bool(c, "allowRegistration", true));
        m.put("requireEmailVerification", bool(c, "requireEmailVerification", false));
        m.put("allowGuestBrowse", bool(c, "allowGuestBrowse", true));
        m.put("allowChangeUsername", bool(c, "allowChangeUsername", true));
        m.put("enableProfileRace", bool(c, "enableProfileRace", true));
        int usernameMin = runtimeSettings.usernameMinLength();
        int passwordMin = runtimeSettings.passwordMinLength();
        m.put("usernameMinLength", usernameMin > 0 ? usernameMin : 3);
        m.put("passwordMinLength", passwordMin > 0 ? passwordMin : 8);
        m.put("mailAvailable", MailSettings.read(sysConfigService.getConfig(MailSettings.CONFIG_KEY), null)
                .configuredApartFromPassword());
        return m;
    }

    private Map<String, Object> buildContent() {
        Map<String, Object> c = sysConfigService.getConfig("content_policy");
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("allowComments", Boolean.TRUE.equals(c.get("allowComments")));
        m.put("commentRequireReview", bool(c, "commentRequireReview", false));
        m.put("allowDanmaku", bool(c, "allowDanmaku", true));
        m.put("requireReviewBeforePublish", runtimeSettings.requireReviewBeforePublish());
        m.put("downloadLinkHosts", runtimeSettings.downloadPolicy().linkHosts());
        return m;
    }

    private Map<String, Object> buildCommunity() {
        CommunityPolicy policy = CommunityPolicy.of(runtimeSettings);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("allowNewThreads", policy.allowNewThreads());
        m.put("threadRequireReview", policy.threadRequireReview());
        m.put("allowGuestView", policy.allowGuestView());
        m.put("dailyPostLimit", policy.dailyPostLimit());
        m.put("minLevelToPost", policy.minLevelToPost());
        return m;
    }

    private Map<String, Object> buildUpload() {
        UploadPolicy policy = runtimeSettings.uploadPolicy();
        Map<String, Object> m = new LinkedHashMap<>();
        for (UploadCategory category : UploadCategory.values()) {
            UploadPolicy.Rule rule = policy.rule(category);
            m.put(category.key(), Map.of("extensions", rule.extensions(), "maxBytes", rule.maxBytes()));
        }
        return m;
    }

    private Map<String, Object> buildAnnouncement() {
        Map<String, Object> c = sysConfigService.getConfig("announcement");
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("maintenanceMode", bool(c, "maintenanceMode", false));
        m.put("maintenanceNotice", str(c, "maintenanceNotice", ""));
        m.put("announcementEnabled", bool(c, "announcementEnabled", false));
        m.put("announcementText", str(c, "announcementText", ""));
        m.put("announcementLevel", str(c, "announcementLevel", "info"));
        return m;
    }

    private static String str(Map<String, Object> c, String key, String def) {
        if (c == null) return def;
        Object v = c.get(key);
        return v == null ? def : String.valueOf(v);
    }

    private static boolean bool(Map<String, Object> c, String key, boolean def) {
        if (c == null) return def;
        Object v = c.get(key);
        if (v == null) return def;
        if (v instanceof Boolean b) return b;
        return Boolean.parseBoolean(String.valueOf(v));
    }
}
