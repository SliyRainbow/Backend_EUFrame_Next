package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider.DownloadPolicy;
import com.eypasoft.euframe.common.utils.RateLimiter;
import com.eypasoft.euframe.content.application.port.out.ViewerAccessPassPort;
import org.springframework.stereotype.Component;

/**
 * 下载准入与限流治理。登录要求与两档速率上限均来自管理员可配的
 * {@link RuntimeSettingsProvider#downloadPolicy()}（download_policy 配置组），阈值在此唯一收口。
 *
 * <p>这是防资源盗窃 / 批量抓取的核心闸门，只作用于「签发下载 URL」这一步：
 * 未登录（策略要求登录时）抛 401；任一维度超限抛 429。
 * 登录用户按「是否持有效通行证(VIP)」在标准档 / 通行证档之间选取限额；
 * 带宽本身走对象存储预签名，不经应用服务器。</p>
 */
@Component
public class DownloadRateGuard {

    private static final long ONE_MINUTE_SECONDS = 60L;
    private static final long ONE_HOUR_SECONDS = 3600L;

    private final RuntimeSettingsProvider settings;
    private final RateLimiter rateLimiter;
    private final ViewerAccessPassPort accessPasses;

    public DownloadRateGuard(RuntimeSettingsProvider settings, RateLimiter rateLimiter, ViewerAccessPassPort accessPasses) {
        this.settings = settings;
        this.rateLimiter = rateLimiter;
        this.accessPasses = accessPasses;
    }

    /**
     * @param userId   当前登录用户 id；未登录为 {@code null}
     * @param clientIp 经受信代理解析后的真实客户端 IP；为空则跳过 IP 维度，而非放大成全局拒绝
     * @throws BusinessException 401（策略要求登录但未登录）或 429（超出任一限流维度）
     */
    public void enforce(Long userId, String clientIp) {
        DownloadPolicy policy = settings.downloadPolicy();

        if (policy.requireLogin() && userId == null) {
            throw new BusinessException(401, "请登录后再下载");
        }

        // 登录用户：按是否持有效通行证选档，分钟窗防突发、小时窗防累积抓取，任一超限即拒。
        if (userId != null) {
            DownloadPolicy.Tier tier = policy.tier(accessPasses.activePassRating(userId).isPresent());
            if (!rateLimiter.tryAcquire("download:user:min:" + userId, tier.perMinute(), ONE_MINUTE_SECONDS)
                    || !rateLimiter.tryAcquire("download:user:hour:" + userId, tier.perHour(), ONE_HOUR_SECONDS)) {
                throw tooFrequent();
            }
        }

        // IP 维度：拦截同 IP 多账号轮换的批量抓取（与档位无关）。
        if (clientIp != null && !clientIp.isBlank()
                && !rateLimiter.tryAcquire("download:ip:hour:" + clientIp, policy.ipPerHour(), ONE_HOUR_SECONDS)) {
            throw tooFrequent();
        }
    }

    private static BusinessException tooFrequent() {
        return new BusinessException(429, "下载过于频繁，请稍后再试");
    }
}
