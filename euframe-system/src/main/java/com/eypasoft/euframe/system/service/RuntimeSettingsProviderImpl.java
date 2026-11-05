package com.eypasoft.euframe.system.service;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.Map;

@Service
public class RuntimeSettingsProviderImpl implements RuntimeSettingsProvider {
    private final SysConfigService configs;
    private final SystemConfigurationSecrets secrets;
    public RuntimeSettingsProviderImpl(SysConfigService configs, SystemConfigurationSecrets secrets) {
        this.configs = configs;
        this.secrets = secrets;
    }
    public boolean allowRegistration() { return bool("user_policy", "allowRegistration", true); }
    public boolean requireEmailVerification() { return bool("user_policy", "requireEmailVerification", false); }
    public String siteName() {
        String name = str("site_basic", "siteName", "EUFrame").trim();
        return name.isEmpty() ? "EUFrame" : name;
    }
    public String defaultAvatarUrl() { return str("user_policy", "defaultAvatarUrl", ""); }
    /**
     * 评论是写操作策略，配置缺失、类型非法或读取失败时必须拒绝。
     * 仅数据库中明确保存的 Boolean.TRUE 才允许发表评论。
     */
    public boolean allowComments() {
        try {
            Map<String, Object> contentPolicy = configs.getConfig("content_policy");
            return contentPolicy != null && Boolean.TRUE.equals(contentPolicy.get("allowComments"));
        } catch (RuntimeException e) {
            return false;
        }
    }
    public boolean allowDanmaku() { return bool("content_policy", "allowDanmaku", true); }
    public boolean requireReviewBeforePublish() { return bool("content_policy", "requireReviewBeforePublish", true); }
    /** 功能开关，缺省与前端 system-settings-schema 的 default 一致（true），不是安全策略。 */
    public boolean mallEnabled() { return bool("mall_policy", "mallEnabled", true); }
    /** 功能开关，缺省与前端 system-settings-schema 的 default 一致（true）。 */
    public boolean allowPointsPayment() { return bool("mall_policy", "allowPointsPayment", true); }
    /** 上架审核缺省开启；与发布审核同理，放宽只能来自明确保存的配置。 */
    public boolean requireProductReview() { return bool("mall_policy", "requireProductReview", true); }
    /** 单笔提现下限，缺省与前端 system-settings-schema 的 default 一致（100 元）；非法或不为正一律回退缺省。 */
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
    /**
     * 分级门禁是安全策略：缺省值必须偏严，放宽只能来自明确保存的配置。
     * 游客与登录用户缺省都只到 GENERAL——TEEN 及以上要有通行证（站点规则），登录本身不抬高分级。
     */
    public String guestViewerRating() { return str("content_policy", "guestViewerRating", "GENERAL"); }
    public String defaultViewerRating() { return str("content_policy", "defaultViewerRating", "GENERAL"); }
    public QqOAuthSettings qqOAuth() {
        Map<String, Object> c = configs.getConfig("oauth_config");
        return new QqOAuthSettings(bool(c, "qqEnabled", false), str(c, "qqAppId", ""), secrets.read("oauth_config", "qqAppKey"), str(c, "qqRedirectUri", ""));
    }
    /** 站点基础 URL：支付回调等必须绝对地址的链接从这里推导。 */
    public String siteUrl() { return str("site_basic", "siteUrl", ""); }
    /** 易支付通道：密钥走 secrets 解密，绝不进共享配置缓存（那里只放公开字段）。 */
    public EpaySettings epay() {
        Map<String, Object> c = configs.getConfig("mall_payment");
        return new EpaySettings(bool(c, "epayEnabled", false),
                str(c, "epayGateway", "https://order.eqmemory.cn"), str(c, "epayPid", ""),
                secrets.read("mall_payment", "epayKey"));
    }

    private static final DownloadPolicy DEFAULT_DOWNLOAD_POLICY = new DownloadPolicy(
            true, new DownloadPolicy.Tier(20, 200), new DownloadPolicy.Tier(60, 600), 400, DownloadLinkHosts.DEFAULTS);

    /**
     * 下载策略读取：配置缺失 / 类型非法 / 读取失败一律回退安全默认；非正阈值同样回退——
     * RateLimiter 把 limit&lt;=0 视为放行，绝不能让误配的 0 或负数变成"下载不限速"。
     * 标准档键 userPerMinute/userPerHour，通行证档键 passPerMinute/passPerHour。
     */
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
                    positiveInt(c, "ipPerHour", DEFAULT_DOWNLOAD_POLICY.ipPerHour()),
                    linkHosts(c));
        } catch (RuntimeException e) {
            return DEFAULT_DOWNLOAD_POLICY;
        }
    }

    /** 配置不可用时暂停上传，不能用初始规则覆盖管理员已经设置的禁传限制。 */
    public com.eypasoft.euframe.common.model.UploadPolicy uploadPolicy() {
        try {
            return UploadPolicySettings.read(configs.getConfig(UploadPolicySettings.CONFIG_KEY));
        } catch (RuntimeException failure) {
            throw new BusinessException(503, "upload.policy_unavailable", "上传规则暂不可用，请稍后重试");
        }
    }

    /** 存进来的都校验过；万一读到坏值，退回默认列表而不是放开 */
    private static java.util.List<String> linkHosts(Map<String, Object> c) {
        Object value = c.get("linkHosts");
        try {
            return DownloadLinkHosts.parse(value == null ? null : String.valueOf(value));
        } catch (IllegalArgumentException invalid) {
            return DownloadLinkHosts.DEFAULTS;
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
    private static boolean bool(Map<String, Object> c, String key, boolean def) {
        Object v = c.get(key);
        return v == null ? def : (v instanceof Boolean b ? b : Boolean.parseBoolean(String.valueOf(v)));
    }
    private String str(String group, String key, String def) { return str(configs.getConfig(group), key, def); }
    private static String str(Map<String, Object> c, String key, String def) {
        Object v = c.get(key);
        return v == null ? def : String.valueOf(v);
    }
}
