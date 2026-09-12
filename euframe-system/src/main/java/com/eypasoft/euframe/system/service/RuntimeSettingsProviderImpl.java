package com.eypasoft.euframe.system.service;

import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.Map;

@Service
public class RuntimeSettingsProviderImpl implements RuntimeSettingsProvider {
    private final SysConfigService configs;
    public RuntimeSettingsProviderImpl(SysConfigService configs) { this.configs = configs; }
    @Transactional(readOnly = true)
    public boolean allowRegistration() { return bool("user_policy", "allowRegistration", true); }
    @Transactional(readOnly = true)
    public String defaultAvatarUrl() { return str("user_policy", "defaultAvatarUrl", ""); }
    /**
     * 评论是写操作策略，配置缺失、类型非法或读取失败时必须拒绝。
     * 仅数据库中明确保存的 Boolean.TRUE 才允许发表评论。
     */
    @Transactional(readOnly = true)
    public boolean allowComments() {
        try {
            Map<String, Object> contentPolicy = configs.getConfig("content_policy");
            return contentPolicy != null && Boolean.TRUE.equals(contentPolicy.get("allowComments"));
        } catch (RuntimeException e) {
            return false;
        }
    }
    @Transactional(readOnly = true)
    public boolean allowDanmaku() { return bool("content_policy", "allowDanmaku", true); }
    @Transactional(readOnly = true)
    public boolean requireReviewBeforePublish() { return bool("content_policy", "requireReviewBeforePublish", true); }
    /** 分级门禁是安全策略：缺省值必须偏严（游客 GENERAL、登录 TEEN），放宽只能来自明确保存的配置。 */
    @Transactional(readOnly = true)
    public String guestViewerRating() { return str("content_policy", "guestViewerRating", "GENERAL"); }
    @Transactional(readOnly = true)
    public String defaultViewerRating() { return str("content_policy", "defaultViewerRating", "TEEN"); }
    @Transactional(readOnly = true)
    public QqOAuthSettings qqOAuth() {
        Map<String, Object> c = configs.getConfig("oauth_config");
        return new QqOAuthSettings(bool(c, "qqEnabled", false), str(c, "qqAppId", ""), str(c, "qqAppKey", ""), str(c, "qqRedirectUri", ""));
    }

    private static final DownloadPolicy DEFAULT_DOWNLOAD_POLICY = new DownloadPolicy(
            true, new DownloadPolicy.Tier(20, 200), new DownloadPolicy.Tier(60, 600), 400);

    /**
     * 下载策略读取：配置缺失 / 类型非法 / 读取失败一律回退安全默认；非正阈值同样回退——
     * RateLimiter 把 limit&lt;=0 视为放行，绝不能让误配的 0 或负数变成"下载不限速"。
     * 标准档键 userPerMinute/userPerHour，通行证档键 passPerMinute/passPerHour。
     */
    @Transactional(readOnly = true)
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
            return new DownloadPolicy(
                    bool(c, "requireLogin", DEFAULT_DOWNLOAD_POLICY.requireLogin()),
                    standard, pass,
                    positiveInt(c, "ipPerHour", DEFAULT_DOWNLOAD_POLICY.ipPerHour()));
        } catch (RuntimeException e) {
            return DEFAULT_DOWNLOAD_POLICY;
        }
    }

    private static int positiveInt(Map<String, Object> c, String key, int def) {
        Object v = c.get(key);
        if (v == null) return def;
        int parsed;
        if (v instanceof Number n) parsed = n.intValue();
        else {
            try { parsed = Integer.parseInt(String.valueOf(v).trim()); }
            catch (NumberFormatException e) { return def; }
        }
        return parsed > 0 ? parsed : def;
    }

    private boolean bool(String group, String key, boolean def) { return bool(configs.getConfig(group), key, def); }
    private static boolean bool(Map<String, Object> c, String key, boolean def) { Object v=c.get(key); return v==null?def:(v instanceof Boolean b?b:Boolean.parseBoolean(String.valueOf(v))); }
    private String str(String group, String key, String def) { return str(configs.getConfig(group), key, def); }
    private static String str(Map<String, Object> c, String key, String def) { Object v=c.get(key); return v==null?def:String.valueOf(v); }
}
