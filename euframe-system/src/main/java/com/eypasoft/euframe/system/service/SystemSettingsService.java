package com.eypasoft.euframe.system.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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

    public SystemSettingsService(SysConfigService sysConfigService) {
        this.sysConfigService = sysConfigService;
    }

    /**
     * 组装前台可消费的公开设置。结构稳定，前端按分组读取：
     *   { site, modules, registration, content, announcement }
     */
    @Transactional(readOnly = true)
    public Map<String, Object> getPublicSettings() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("site", buildSite());
        out.put("modules", buildModules());
        out.put("registration", buildRegistration());
        out.put("content", buildContent());
        out.put("announcement", buildAnnouncement());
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
        return m;
    }

    private Map<String, Object> buildContent() {
        Map<String, Object> c = sysConfigService.getConfig("content_policy");
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("allowComments", Boolean.TRUE.equals(c.get("allowComments")));
        m.put("allowDanmaku", bool(c, "allowDanmaku", true));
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
