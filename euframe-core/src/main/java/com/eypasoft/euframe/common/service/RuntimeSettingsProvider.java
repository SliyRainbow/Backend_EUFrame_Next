package com.eypasoft.euframe.common.service;

import java.math.BigDecimal;

/** Cross-module, read-only runtime policy SPI implemented by the system module. */
public interface RuntimeSettingsProvider {
    boolean allowRegistration();

    /**
     * 注册要不要先验证邮箱（{@code user_policy.requireEmailVerification}），缺省关闭。
     * 开着时邮件发不出去，注册就走不通——这是有意的：反垃圾注册的开关不能因为邮件坏了就悄悄失效。
     */
    boolean requireEmailVerification();

    /** 站点名称（{@code site_basic.siteName}），写进验证码邮件；未配置时为 EUFrame，与前台公开设置一致 */
    String siteName();

    String defaultAvatarUrl();
    boolean allowComments();
    boolean allowDanmaku();
    boolean requireReviewBeforePublish();

    /**
     * 商城是否对外开放，管理员在 {@code mall_policy} 配置组维护。
     *
     * <p>关闭时店面接口直接拒绝，而不只是前端不显示入口——「关掉商城」不能只是把链接藏起来。</p>
     *
     * <p>缺省 {@code true}：这不是安全策略，而是功能开关，缺省值必须与前端
     * {@code system-settings-schema.ts} 里 {@code mallEnabled} 的 default 一致，
     * 否则后台显示「已开启」而后端按关闭处理，是一种查不出来的分叉。</p>
     */
    boolean mallEnabled();

    /**
     * 买家能否用积分支付订单，管理员在 {@code mall_policy} 配置组维护。
     *
     * <p>积分支付在下单事务内实时扣减，没有回调窗口；关掉它只影响新支付，
     * 已用积分支付的订单不受影响。缺省 {@code true}，与 {@link #mallEnabled()} 同理——
     * 功能开关的缺省必须与前端 system-settings-schema 的 default 一致。</p>
     */
    boolean allowPointsPayment();

    /**
     * 商户上架商品是否需要管理员先审核，管理员在 {@code mall_policy} 配置组维护。
     *
     * <p>这只决定<em>商户提交后落到哪个状态</em>（开：IN_REVIEW；关：直接 LISTED）。
     * 它<strong>不</strong>影响管理员的处置能力——无论开关如何，管理员始终可以修改、
     * 驳回（REJECTED）与强制下架（SUSPENDED）任何商品。把这两件事混在一个开关里，
     * 等于让运营关掉审核的同时也交出了事后处置权。
     *
     * <p>缺失或非法时回退 {@code true}：审核是内容安全策略，缺省一律偏严。
     */
    boolean requireProductReview();

    /**
     * 店铺单笔提现的最低金额（元），管理员在 {@code mall_policy} 配置组维护。
     *
     * <p>缺失、非法或不为正时回退 100，与前端 system-settings-schema 里 {@code minWithdrawAmount} 的 default 一致。</p>
     */
    BigDecimal minWithdrawAmount();

    /**
     * 游客（未登录）的最高可见内容分级。合法值 GENERAL/TEEN/MATURE/ADULT，缺省 GENERAL。
     * 解析与兜底由内容模块的 ViewerContentRatingService 统一完成，这里只透传配置字符串。
     */
    String guestViewerRating();

    /** 已登录但无通行证用户的最高可见分级。合法值同上，缺省 GENERAL（TEEN 及以上要有通行证）。 */
    String defaultViewerRating();

    QqOAuthSettings qqOAuth();

    /**
     * 站点基础 URL（{@code site_basic.siteUrl}），供拼支付回调这类必须绝对地址的链接。
     * 未配置时为空串——调用方（如支付通道）应把它视为「未配置」而不是拼出相对地址。
     */
    String siteUrl();

    /**
     * 易支付（EPay）现金支付通道配置，管理员在 {@code mall_payment} 配置组维护。
     * 商户密钥经 {@code SystemConfigurationSecrets} 加密存储，读取时解密——
     * 它绝不出现在任何响应或日志里。
     */
    EpaySettings epay();

    /**
     * 易支付通道配置。四者齐全（开关开、网关、商户号、密钥）才算配好——
     * 缺任何一项发起支付都是 503，而不是带着半个配置去撞网关。
     */
    record EpaySettings(boolean enabled, String gateway, String pid, String key) {

        /**
         * 网关还必须是 https：查单协议把商户密钥放在请求地址里，走 http 就是明文，
         * 支付跳转也可能被中途改写。后台保存时已经拒收这样的地址，
         * 早先存进库里的这里同样按「未配置」处理。规则见 {@link #isSecureGateway}。
         */
        public boolean configured() {
            return enabled && isSecureGateway(gateway)
                    && pid != null && !pid.isBlank() && key != null && !key.isBlank();
        }

        /** 网关下某个脚本的完整地址，如 {@code endpoint("submit.php")}；网关末尾带不带斜杠都一样。 */
        public String endpoint(String script) {
            String base = gateway.strip();
            while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
            return base + "/" + script;
        }

        /**
         * 网关地址能不能用：有主机名，不带用户信息、查询串与片段（那些会和协议参数混在一起），并且是 https——
         * 唯一的例外是本机回环地址上的 http：请求不出本机，密钥不会走到网络上，本地联调桩与同机的转发代理都靠它。
         * 回环只认字面量（localhost、127.0.0.1、::1），不做 DNS 解析。
         */
        public static boolean isSecureGateway(String gateway) {
            if (gateway == null || gateway.isBlank()) return false;
            try {
                java.net.URI uri = new java.net.URI(gateway.strip());
                String host = uri.getHost();
                if (host == null || host.isBlank() || uri.getRawUserInfo() != null
                        || uri.getRawQuery() != null || uri.getRawFragment() != null) {
                    return false;
                }
                return "https".equalsIgnoreCase(uri.getScheme())
                        || "http".equalsIgnoreCase(uri.getScheme()) && LOOPBACK_HOSTS.contains(host.toLowerCase(java.util.Locale.ROOT));
            } catch (java.net.URISyntaxException invalid) {
                return false;
            }
        }

        private static final java.util.Set<String> LOOPBACK_HOSTS = java.util.Set.of("localhost", "127.0.0.1", "[::1]");
    }

    /**
     * 下载准入与限流策略，管理员在 {@code download_policy} 配置组维护。
     * 实现方在配置缺失、类型非法或读取失败时必须回退到保守默认（需登录 + 收敛上限），
     * 绝不回退成"无限制"——限流是安全策略，缺省一律偏严。
     */
    DownloadPolicy downloadPolicy();

    /**
     * 上传规则（每类允许的格式与单个文件上限），管理员在 {@code upload_policy} 配置组维护。
     * 配置缺失或读到坏值时回退到 {@link com.eypasoft.euframe.common.model.UploadCategory} 的缺省——
     * 缺省只放行清单里服务端能核验的格式，不会因为坏配置变成「什么都能传」。
     */
    com.eypasoft.euframe.common.model.UploadPolicy uploadPolicy();

    record QqOAuthSettings(boolean enabled, String appId, String appKey, String redirectUri) {
        public boolean configured() {
            return enabled && appId != null && !appId.isBlank() && appKey != null && !appKey.isBlank()
                    && redirectUri != null && !redirectUri.isBlank();
        }
    }

    /**
     * 下载准入与限流阈值，分「标准用户 / 通行证(VIP)用户」两档。
     *
     * @param requireLogin 是否要求登录后才能下载
     * @param standard     标准用户档（每分钟 / 每小时上限）
     * @param pass         持有效通行证用户档（通常更宽松）
     * @param ipPerHour    单 IP 每小时下载上限（跨账号、与档位无关，防同 IP 多账号批量抓取）
     * @param linkHosts    游戏网盘链接允许的域名（小写，放行自身及子域名）
     */
    record DownloadPolicy(boolean requireLogin, Tier standard, Tier pass, int ipPerHour, java.util.List<String> linkHosts) {

        public DownloadPolicy {
            linkHosts = linkHosts == null ? java.util.List.of() : java.util.List.copyOf(linkHosts);
        }

        /** 网盘链接的域名是否在白名单里：与某条相同，或是它的子域名（alipan.com 放行 www.alipan.com）。 */
        public boolean allowsLinkHost(String host) {
            if (host == null || host.isBlank()) return false;
            String candidate = host.toLowerCase(java.util.Locale.ROOT);
            if (candidate.endsWith(".")) candidate = candidate.substring(0, candidate.length() - 1);
            for (String allowed : linkHosts) {
                if (candidate.equals(allowed) || candidate.endsWith("." + allowed)) return true;
            }
            return false;
        }

        /** 按是否持有效通行证选择档位。 */
        public Tier tier(boolean passHolder) {
            return passHolder ? pass : standard;
        }

        /** 单档的每分钟 / 每小时下载上限。 */
        public record Tier(int perMinute, int perHour) {
        }
    }
}
