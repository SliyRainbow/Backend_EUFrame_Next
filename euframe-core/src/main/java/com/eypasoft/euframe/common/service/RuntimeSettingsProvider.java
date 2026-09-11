package com.eypasoft.euframe.common.service;

/** Cross-module, read-only runtime policy SPI implemented by the system module. */
public interface RuntimeSettingsProvider {
    boolean allowRegistration();
    String defaultAvatarUrl();
    boolean allowComments();
    boolean allowDanmaku();
    boolean requireReviewBeforePublish();

    /**
     * 游客（未登录）的最高可见内容分级。合法值 GENERAL/TEEN/MATURE/ADULT，缺省 GENERAL。
     * 解析与兜底由内容模块的 ViewerContentRatingService 统一完成，这里只透传配置字符串。
     */
    String guestViewerRating();

    /** 已登录但无通行证用户的最高可见分级。合法值同上，缺省 TEEN。 */
    String defaultViewerRating();

    QqOAuthSettings qqOAuth();

    /**
     * 下载准入与限流策略，管理员在 {@code download_policy} 配置组维护。
     * 实现方在配置缺失、类型非法或读取失败时必须回退到保守默认（需登录 + 收敛上限），
     * 绝不回退成"无限制"——限流是安全策略，缺省一律偏严。
     */
    DownloadPolicy downloadPolicy();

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
     */
    record DownloadPolicy(boolean requireLogin, Tier standard, Tier pass, int ipPerHour) {

        /** 按是否持有效通行证选择档位。 */
        public Tier tier(boolean passHolder) {
            return passHolder ? pass : standard;
        }

        /** 单档的每分钟 / 每小时下载上限。 */
        public record Tier(int perMinute, int perHour) {
        }
    }
}
