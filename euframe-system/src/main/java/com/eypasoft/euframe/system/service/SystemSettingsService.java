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
        out.put("allowPointsPayment", runtimeSettings.allowPointsPayment());
        out.put("recharge", RechargeDisplaySettings.read(sysConfigService.getConfig("mall_payment")));
        Map<String, Object> oauthConfig = sysConfigService.getConfig("oauth_config");
        out.put("oauth", Map.of("qqEnabled", ConfigMapValues.booleanValue(oauthConfig, "qqEnabled", false)));
        return out;
    }

    private Map<String, Object> buildSite() {
        Map<String, Object> c = sysConfigService.getConfig("site_basic");
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("siteName", ConfigMapValues.stringValue(c, "siteName", "EUFrame"));
        m.put("siteUrl", ConfigMapValues.stringValue(c, "siteUrl", ""));
        m.put("logoUrl", ConfigMapValues.stringValue(c, "logoUrl", ""));
        m.put("faviconUrl", ConfigMapValues.stringValue(c, "faviconUrl", ""));
        m.put("homeHeroUrl", ConfigMapValues.stringValue(c, "homeHeroUrl", ""));
        m.put("authBannerUrl", ConfigMapValues.stringValue(c, "authBannerUrl", ""));
        m.put("ogImageUrl", ConfigMapValues.stringValue(c, "ogImageUrl", ""));
        m.put("mascotName", ConfigMapValues.stringValue(c, "mascotName", ""));
        m.put("slogan", ConfigMapValues.stringValue(c, "slogan", ""));
        m.put("description", ConfigMapValues.stringValue(c, "description", ""));
        m.put("keywords", ConfigMapValues.stringValue(c, "keywords", ""));
        m.put("icpBeian", ConfigMapValues.stringValue(c, "icpBeian", ""));
        m.put("policeBeian", ConfigMapValues.stringValue(c, "policeBeian", ""));
        m.put("copyright", ConfigMapValues.stringValue(c, "copyright", ""));
        m.put("contactEmail", ConfigMapValues.stringValue(c, "contactEmail", ""));
        return m;
    }

    private Map<String, Object> buildModules() {
        Map<String, Object> c = sysConfigService.getConfig("feature_modules");
        FeatureModules modules = FeatureModules.of(runtimeSettings);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("video", ConfigMapValues.booleanValue(c, "video", modules.video()));
        m.put("music", ConfigMapValues.booleanValue(c, "music", modules.music()));
        m.put("gallery", ConfigMapValues.booleanValue(c, "gallery", modules.gallery()));
        m.put("literature", ConfigMapValues.booleanValue(c, "literature", modules.literature()));
        m.put("games", ConfigMapValues.booleanValue(c, "games", modules.games()));
        m.put("community", ConfigMapValues.booleanValue(c, "community", modules.community()));
        m.put("market", ConfigMapValues.booleanValue(c, "market", true) && runtimeSettings.mallEnabled());
        m.put("search", ConfigMapValues.booleanValue(c, "search", modules.search()));
        m.put("mascot", ConfigMapValues.booleanValue(c, "mascot", modules.mascot()));
        m.put("checkin", ConfigMapValues.booleanValue(c, "checkin", modules.checkin()));
        m.put("contentPass", ConfigMapValues.booleanValue(c, "contentPass", modules.contentPass()));
        m.put("decorations", ConfigMapValues.booleanValue(c, "decorations", modules.decorations()));
        m.put("userTheme", ConfigMapValues.booleanValue(c, "userTheme", modules.userTheme()));
        m.put("messages", ConfigMapValues.booleanValue(c, "messages", modules.messages()));
        return m;
    }

    private Map<String, Object> buildRegistration() {
        Map<String, Object> c = sysConfigService.getConfig("user_policy");
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("allowRegistration", ConfigMapValues.booleanValue(c, "allowRegistration", true));
        m.put("requireEmailVerification", ConfigMapValues.booleanValue(c, "requireEmailVerification", false));
        m.put("allowGuestBrowse", ConfigMapValues.booleanValue(c, "allowGuestBrowse", true));
        m.put("allowChangeUsername", ConfigMapValues.booleanValue(c, "allowChangeUsername", true));
        m.put("enableProfileRace", ConfigMapValues.booleanValue(c, "enableProfileRace", true));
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
        m.put("commentRequireReview", ConfigMapValues.booleanValue(c, "commentRequireReview", false));
        m.put("allowDanmaku", ConfigMapValues.booleanValue(c, "allowDanmaku", true));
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
        m.put("maintenanceMode", ConfigMapValues.booleanValue(c, "maintenanceMode", false));
        m.put("maintenanceNotice", ConfigMapValues.stringValue(c, "maintenanceNotice", ""));
        m.put("announcementEnabled", ConfigMapValues.booleanValue(c, "announcementEnabled", false));
        m.put("announcementText", ConfigMapValues.stringValue(c, "announcementText", ""));
        m.put("announcementLevel", ConfigMapValues.stringValue(c, "announcementLevel", "info"));
        return m;
    }
}
