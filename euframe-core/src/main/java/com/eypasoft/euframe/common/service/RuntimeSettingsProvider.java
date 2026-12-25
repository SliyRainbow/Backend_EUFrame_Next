package com.eypasoft.euframe.common.service;

import com.eypasoft.euframe.common.utils.SensitiveWordMatcher;

import java.math.BigDecimal;
import java.util.Locale;

/**
 * 跨模块只读运行时策略查询接口，由 {@code euframe-system} 模块提供实现。
 */
public interface RuntimeSettingsProvider {

    /** 供纯单元测试使用的默认策略实例。 */
    RuntimeSettingsProvider DEFAULTS = new RuntimeSettingsProvider() {
        @Override public boolean allowRegistration() { return true; }
        @Override public boolean requireEmailVerification() { return false; }
        @Override public String siteName() { return "EUFrame"; }
        @Override public String defaultAvatarUrl() { return ""; }
        @Override public boolean allowComments() { return true; }
        @Override public boolean allowDanmaku() { return true; }
        @Override public boolean requireReviewBeforePublish() { return true; }
        @Override public boolean mallEnabled() { return true; }
        @Override public boolean allowPointsPayment() { return true; }
        @Override public boolean requireProductReview() { return true; }
        @Override public BigDecimal minWithdrawAmount() { return BigDecimal.valueOf(100); }
        @Override public QqOAuthSettings qqOAuth() { return new QqOAuthSettings(false, "", "", ""); }
        @Override public String siteUrl() { return ""; }
        @Override public EpaySettings epay() { return new EpaySettings(false, "", "", "", "", false, false); }
        @Override public DownloadPolicy downloadPolicy() {
            return new DownloadPolicy(true, new DownloadPolicy.Tier(20, 200),
                    new DownloadPolicy.Tier(60, 600), 400, java.util.List.of());
        }
        @Override public com.eypasoft.euframe.common.model.UploadPolicy uploadPolicy() {
            throw new UnsupportedOperationException("Upload policy is not configured on DEFAULTS");
        }
    };

    boolean allowRegistration();

    /**
     * 是否要求注册前验证邮箱，默认关闭。
     * 启用后邮件发送失败须保留验证要求，不得降级为无验证注册。
     */
    boolean requireEmailVerification();

    /** 是否允许未登录访客浏览公开内容，默认开启。 */
    default boolean allowGuestBrowse() {
        return true;
    }

    /** 是否允许已注册用户自行修改用户名，默认开启。 */
    default boolean allowChangeUsername() {
        return true;
    }

    /** 新注册账号授予的初始角色（仅允许 {@code USER} 或 {@code EDITOR}），默认 {@code USER}。 */
    default String defaultRole() {
        return "USER";
    }

    /** 用户名最小长度（区间 3–20），默认 3。 */
    default int usernameMinLength() {
        return 3;
    }

    /** 密码最小长度（区间 6–32），默认 8。 */
    default int passwordMinLength() {
        return 8;
    }

    /** 站点名称（{@code site_basic.siteName}），未配置时回退为 {@code EUFrame}。 */
    String siteName();

    /** 站点 Logo 地址（{@code site_basic.logoUrl}），供维护页等白名单静态资源识别。 */
    default String logoUrl() {
        return "";
    }

    /** 站点 Favicon 地址（{@code site_basic.faviconUrl}），供维护页等白名单静态资源识别。 */
    default String faviconUrl() {
        return "";
    }

    String defaultAvatarUrl();

    boolean allowComments();

    /** 发表作品评论是否需要人工先审后发，默认关闭。 */
    default boolean commentRequireReview() {
        return false;
    }

    boolean allowDanmaku();

    boolean requireReviewBeforePublish();

    /** 全局敏感词匹配器，未配置词表时返回 {@link SensitiveWordMatcher#EMPTY}。 */
    default SensitiveWordMatcher sensitiveWordMatcher() {
        return SensitiveWordMatcher.EMPTY;
    }

    /** 社区论坛发帖、审核与游客浏览策略。 */
    default CommunityPolicy communityPolicy() {
        return CommunityPolicy.DEFAULTS;
    }

    /** 全站功能模块入口与读写开关。 */
    default FeatureModules featureModules() {
        return FeatureModules.ALL_ENABLED;
    }

    /** 全站维护模式开关与公告文案。 */
    default MaintenanceSettings maintenance() {
        return MaintenanceSettings.DISABLED;
    }

    /**
     * 商城是否对外开放（由 {@code mall_policy.mallEnabled} 与 {@code feature_modules.market} 共同决定）。
     */
    boolean mallEnabled();

    /** 买家能否使用积分支付订单，默认开启。 */
    boolean allowPointsPayment();

    /** 商户上架商品是否需要管理员先审核，默认开启。 */
    boolean requireProductReview();

    /** 店铺单笔提现最低金额（元），默认 100。 */
    BigDecimal minWithdrawAmount();

    QqOAuthSettings qqOAuth();

    /** 是否启用个人资料中的「种族/身份设定」扩展字段，默认开启。 */
    default boolean enableProfileRace() {
        return true;
    }

    /** 站点基础 URL（{@code site_basic.siteUrl}），供支付回调等需要绝对地址的场景使用。 */
    String siteUrl();

    /**
     * 解析后台配置的站点基础 Origin（如 {@code https://example.com}），供动态 CORS、媒体防盗链、
     * WebSocket 握手与 OAuth 回调地址兜底统一消费。未配置或格式非法时返回空。
     */
    default java.util.Optional<String> siteOrigin() {
        String raw = siteUrl();
        if (raw == null || raw.isBlank()) {
            return java.util.Optional.empty();
        }
        try {
            java.net.URI uri = new java.net.URI(raw.strip());
            String scheme = uri.getScheme();
            String authority = uri.getRawAuthority();
            if (scheme == null || authority == null || authority.isBlank() || uri.getRawUserInfo() != null) {
                return java.util.Optional.empty();
            }
            if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
                return java.util.Optional.empty();
            }
            return java.util.Optional.of(scheme.toLowerCase(Locale.ROOT) + "://" + authority.toLowerCase(Locale.ROOT));
        } catch (java.net.URISyntaxException invalid) {
            return java.util.Optional.empty();
        }
    }

    /** 易支付（EPay）现金支付通道配置。 */
    EpaySettings epay();

    /**
     * 返回当前允许新建收款的易支付表单提交源（Origin 列表）。
     *
     * <p>默认基于 {@link #epay()} 计算；实现类可在支付未开启或参数未齐备时短路返回空列表，
     * 避免高频公开设置接口每次请求查询数据库并解密支付密钥。</p>
     */
    default java.util.List<String> epayFormOrigins() {
        EpaySettings payment = epay();
        return payment != null && payment.acceptsNewPayments()
                ? java.util.List.of(java.net.URI.create(payment.gateway().strip()).resolve("/").toString().replaceFirst("/$", ""))
                : java.util.List.of();
    }

    /**
     * 易支付 V2 配置。商户信息、RSA 密钥齐全且网关安全时 {@link #configured()} 为 {@code true}。
     */
    record EpaySettings(boolean enabled, String gateway,
                        String pid, String merchantPrivateKey, String platformPublicKey, boolean alipayEnabled, boolean wechatEnabled) {
        public java.util.List<com.eypasoft.euframe.common.model.OnlinePaymentChannel> channels() {
            if (!acceptsNewPayments()) return java.util.List.of();
            var result = new java.util.ArrayList<com.eypasoft.euframe.common.model.OnlinePaymentChannel>();
            if (alipayEnabled) result.add(com.eypasoft.euframe.common.model.OnlinePaymentChannel.ALIPAY);
            if (wechatEnabled) result.add(com.eypasoft.euframe.common.model.OnlinePaymentChannel.WECHAT);
            return java.util.List.copyOf(result);
        }

        @Override public String toString() { return "EpaySettings[enabled=" + enabled + "]"; }


        /** 停止新收款后，既有交易仍须使用原商户配置查单、验签和退款。 */
        public boolean acceptsNewPayments() {
            return enabled && configured();
        }

        public boolean configured() {
            return isSecureGateway(gateway)
                    && pid != null && !pid.isBlank() && merchantPrivateKey != null && !merchantPrivateKey.isBlank()
                    && platformPublicKey != null && !platformPublicKey.isBlank();
        }

        public String endpoint(String script) {
            String base = gateway.strip();
            while (base.endsWith("/")) {
                base = base.substring(0, base.length() - 1);
            }
            return base + "/" + script;
        }

        public static boolean isSecureGateway(String gateway) {
            if (gateway == null || gateway.isBlank()) {
                return false;
            }
            try {
                java.net.URI uri = new java.net.URI(gateway.strip());
                String host = uri.getHost();
                if (host == null || host.isBlank() || uri.getRawUserInfo() != null
                        || uri.getRawQuery() != null || uri.getRawFragment() != null) {
                    return false;
                }
                return "https".equalsIgnoreCase(uri.getScheme())
                        || "http".equalsIgnoreCase(uri.getScheme())
                        && LOOPBACK_HOSTS.contains(host.toLowerCase(Locale.ROOT));
            } catch (java.net.URISyntaxException invalid) {
                return false;
            }
        }

        private static final java.util.Set<String> LOOPBACK_HOSTS =
                java.util.Set.of("localhost", "127.0.0.1", "[::1]");
    }

    DownloadPolicy downloadPolicy();

    com.eypasoft.euframe.common.model.UploadPolicy uploadPolicy();

    record QqOAuthSettings(boolean enabled, String appId, String appKey, String redirectUri) {
        public boolean configured() {
            return enabled && appId != null && !appId.isBlank() && appKey != null && !appKey.isBlank()
                    && redirectUri != null && !redirectUri.isBlank();
        }
    }

    /**
     * 社区论坛运行时治理策略。
     *
     * @param allowNewThreads     是否允许普通用户发布新帖
     * @param threadRequireReview 普通用户发帖是否先进入待审核队列
     * @param allowGuestView      是否允许未登录游客浏览论坛
     * @param dailyPostLimit      单账号自然日发帖上限（0 表示不限制）
     * @param minLevelToPost      普通用户发帖最低等级要求（0 表示不限制）
     */
    record CommunityPolicy(
            boolean allowNewThreads,
            boolean threadRequireReview,
            boolean allowGuestView,
            int dailyPostLimit,
            int minLevelToPost
    ) {
        public static final CommunityPolicy DEFAULTS = new CommunityPolicy(true, false, true, 0, 0);

        public static CommunityPolicy of(RuntimeSettingsProvider settings) {
            if (settings == null) {
                return DEFAULTS;
            }
            CommunityPolicy policy = settings.communityPolicy();
            return policy == null ? DEFAULTS : policy;
        }
    }

    /**
     * 公开站点各业务模块启用状态。
     */
    record FeatureModules(
            boolean video,
            boolean music,
            boolean gallery,
            boolean literature,
            boolean games,
            boolean community,
            boolean market,
            boolean search,
            boolean mascot,
            boolean checkin,
            boolean contentPass,
            boolean decorations,
            boolean userTheme,
            boolean messages
    ) {
        public static final FeatureModules ALL_ENABLED =
                new FeatureModules(true, true, true, true, true, true, true, true, true, true, true, true, true, true);

        public FeatureModules(
                boolean video,
                boolean music,
                boolean gallery,
                boolean literature,
                boolean games,
                boolean community,
                boolean market,
                boolean search
        ) {
            this(video, music, gallery, literature, games, community, market, search,
                    true, true, true, true, true, true);
        }

        public static FeatureModules of(RuntimeSettingsProvider settings) {
            if (settings == null) {
                return ALL_ENABLED;
            }
            FeatureModules modules = settings.featureModules();
            return modules == null ? ALL_ENABLED : modules;
        }

        /** 判断指定内容品类（{@code VIDEO/MUSIC/GALLERY/LITERATURE/GAME}）是否启用。 */
        public boolean allowsArticleType(String articleTypeName) {
            if (articleTypeName == null || articleTypeName.isBlank()) {
                return true;
            }
            return switch (articleTypeName.trim().toUpperCase(Locale.ROOT)) {
                case "VIDEO" -> video;
                case "MUSIC" -> music;
                case "GALLERY" -> gallery;
                case "LITERATURE" -> literature;
                case "GAME" -> games;
                default -> true;
            };
        }

        public boolean allContentTypesEnabled() {
            return video && music && gallery && literature && games;
        }

        /** 紧凑状态掩码，用于混合内容流缓存键隔离。 */
        public String contentMask() {
            return (video ? "1" : "0")
                    + (music ? "1" : "0")
                    + (gallery ? "1" : "0")
                    + (literature ? "1" : "0")
                    + (games ? "1" : "0");
        }
    }

    /**
     * 站点维护模式配置。
     */
    record MaintenanceSettings(boolean enabled, String notice) {
        public static final MaintenanceSettings DISABLED = new MaintenanceSettings(false, "");

        public MaintenanceSettings {
            notice = notice == null ? "" : notice.strip();
        }

        public static MaintenanceSettings of(RuntimeSettingsProvider settings) {
            if (settings == null) {
                return DISABLED;
            }
            MaintenanceSettings maintenance = settings.maintenance();
            return maintenance == null ? DISABLED : maintenance;
        }
    }

    /**
     * 媒体下载与在线预览许可签发治理策略。
     *
     * <p>下载限额（{@code standard} / {@code pass} / {@code ipPerHour}）取正整数；
     * 在线媒体预览许可限额（{@code previewStandard} / {@code previewPass} / {@code previewIpPerHour}）支持配置为 {@code 0} 表示不限制。</p>
     */
    record DownloadPolicy(
            boolean requireLogin,
            Tier standard,
            Tier pass,
            int ipPerHour,
            Tier previewStandard,
            Tier previewPass,
            int previewIpPerHour,
            java.util.List<String> linkHosts
    ) {

        public static final Tier DEFAULT_PREVIEW_STANDARD = new Tier(120, 1200);
        public static final Tier DEFAULT_PREVIEW_PASS = new Tier(300, 3000);
        public static final int DEFAULT_PREVIEW_IP_PER_HOUR = 2000;

        public DownloadPolicy {
            previewStandard = previewStandard == null ? DEFAULT_PREVIEW_STANDARD : previewStandard;
            previewPass = previewPass == null ? DEFAULT_PREVIEW_PASS : previewPass;
            linkHosts = linkHosts == null ? java.util.List.of() : java.util.List.copyOf(linkHosts);
        }

        public DownloadPolicy(
                boolean requireLogin,
                Tier standard,
                Tier pass,
                int ipPerHour,
                java.util.List<String> linkHosts
        ) {
            this(requireLogin, standard, pass, ipPerHour, DEFAULT_PREVIEW_STANDARD, DEFAULT_PREVIEW_PASS,
                    DEFAULT_PREVIEW_IP_PER_HOUR, linkHosts);
        }

        public boolean allowsLinkHost(String host) {
            if (host == null || host.isBlank()) {
                return false;
            }
            String candidate = host.toLowerCase(Locale.ROOT);
            if (candidate.endsWith(".")) {
                candidate = candidate.substring(0, candidate.length() - 1);
            }
            for (String allowed : linkHosts) {
                if (candidate.equals(allowed) || candidate.endsWith("." + allowed)) {
                    return true;
                }
            }
            return false;
        }

        public Tier tier(boolean passHolder) {
            return passHolder ? pass : standard;
        }

        public Tier previewTier(boolean passHolder) {
            return passHolder ? previewPass : previewStandard;
        }

        public record Tier(int perMinute, int perHour) {
        }
    }
}
