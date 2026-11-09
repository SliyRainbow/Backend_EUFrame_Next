package com.eypasoft.euframe.system.service;

import com.eypasoft.euframe.common.model.UploadCategory;
import com.eypasoft.euframe.common.model.UploadPolicy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 面向前台的「公开站点设置」装配。
 *
 * 与 {@link SysConfigService}（裸 K-V 存取）不同，这里只暴露**安全白名单字段**，
 * 并在数据库尚未配置时回退到合理默认值，保证前台在全新部署 / 漏配时也能正常运行。
 *
 * 绝不下发敏感字段（邮件密码、对象存储 AK/SK 等）——那些只在管理端可写不可读。
 *
 * 配置键约定见 {@link com.eypasoft.euframe.system.entity.SysConfig}：
 *   site_basic / feature_modules / user_policy / content_policy / announcement ...
 */
@Slf4j
@Service
public class SystemSettingsService {

    private final SysConfigService sysConfigService;
    private final com.eypasoft.euframe.common.service.RuntimeSettingsProvider runtimeSettings;

    public SystemSettingsService(SysConfigService sysConfigService,
                                 com.eypasoft.euframe.common.service.RuntimeSettingsProvider runtimeSettings) {
        this.sysConfigService = sysConfigService;
        this.runtimeSettings = runtimeSettings;
    }

    /**
     * 组装前台可消费的公开设置。结构稳定，前端按分组读取：
     *   { site, quotes, modules, registration, content, announcement, oauth, upload }
     */
    public Map<String, Object> getPublicSettings() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("site", buildSite());
        SiteQuotesSettings quotes = SiteQuotesSettings.read(sysConfigService.getConfig(SiteQuotesSettings.CONFIG_KEY));
        out.put("quotes", new SiteQuotesSettings(quotes.enabled(), quotes.enabled() ? quotes.entries() : java.util.List.of()));
        out.put("modules", buildModules());
        out.put("registration", buildRegistration());
        out.put("content", buildContent());
        out.put("announcement", buildAnnouncement());
        out.put("upload", buildUpload());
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
        Map<String, Object> m = new LinkedHashMap<>();
        // 默认全部开启：综合平台开箱即用，运营按需关闭。
        m.put("video", bool(c, "video", true));
        m.put("music", bool(c, "music", true));
        m.put("gallery", bool(c, "gallery", true));
        m.put("literature", bool(c, "literature", true));
        m.put("games", bool(c, "games", true));
        m.put("community", bool(c, "community", true));
        m.put("market", bool(c, "market", true));
        m.put("search", bool(c, "search", true));
        return m;
    }

    private Map<String, Object> buildRegistration() {
        Map<String, Object> c = sysConfigService.getConfig("user_policy");
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("allowRegistration", bool(c, "allowRegistration", true));
        m.put("requireEmailVerification", bool(c, "requireEmailVerification", false));
        m.put("allowGuestBrowse", bool(c, "allowGuestBrowse", true));
        // 找回密码、更换邮箱要发验证码：邮件没配好时前台直接说明，而不是让人填完才失败
        m.put("mailAvailable", MailSettings.read(sysConfigService.getConfig(MailSettings.CONFIG_KEY), null)
                .configuredApartFromPassword());
        return m;
    }

    private Map<String, Object> buildContent() {
        Map<String, Object> c = sysConfigService.getConfig("content_policy");
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("allowComments", Boolean.TRUE.equals(c.get("allowComments")));
        m.put("allowDanmaku", bool(c, "allowDanmaku", true));
        // 编辑器据此说明「提交」会送审还是直接发布（已发布作品的修改是否直接替换线上内容）
        m.put("requireReviewBeforePublish", runtimeSettings.requireReviewBeforePublish());
        // 投稿页据此提示「支持哪些网盘」并在提交前就地校验；真正的拦截在后端写入校验
        m.put("downloadLinkHosts", runtimeSettings.downloadPolicy().linkHosts());
        return m;
    }

    /** 下发两种模式求值后实际允许的格式，旧客户端也不会把黑名单误当白名单；最终拦截在上传接口。 */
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
        Object v = c.get(key);
        return v == null ? def : String.valueOf(v);
    }

    private static boolean bool(Map<String, Object> c, String key, boolean def) {
        Object v = c.get(key);
        if (v == null) return def;
        if (v instanceof Boolean b) return b;
        return Boolean.parseBoolean(String.valueOf(v));
    }
}
