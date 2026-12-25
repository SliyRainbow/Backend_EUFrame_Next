package com.eypasoft.euframe.content.adapter.in.web;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider.DownloadPolicy;
import com.eypasoft.euframe.security.RateLimiter;
import com.eypasoft.euframe.content.application.port.out.ViewerAccessPassPort;
import org.springframework.stereotype.Component;

/**
 * 媒体下载与在线预览许可签发准入及限流治理组件。
 *
 * <p>登录门槛与标准档/通行证档速率配额均动态读取自后台系统配置
 * {@link RuntimeSettingsProvider#downloadPolicy()}（{@code download_policy} 配置组），支持运营实时调整且无需重启服务。
 * 限流仅作用于控制面签发访问许可的时刻；数据面字节传输由边缘网关或对象存储直传承载，不占用应用服务器带宽。</p>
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
     * 校验附件/电子书下载准入与配额。
     *
     * @param userId   当前已认证用户主键；未登录为 {@code null}
     * @param clientIp 经受信代理解析的客户端真实 IP；为空时跳过 IP 维度
     */
    public void enforce(Long userId, String clientIp) {
        DownloadPolicy policy = settings.downloadPolicy();

        if (policy.requireLogin() && userId == null) {
            throw new BusinessException(401, "请登录后再下载");
        }

        boolean hasIp = clientIp != null && !clientIp.isBlank();
        if (userId != null) {
            DownloadPolicy.Tier tier = policy.tier(accessPasses.activePassRating(userId).isPresent());
            if (!rateLimiter.tryAcquire("download:user:min:" + userId, tier.perMinute(), ONE_MINUTE_SECONDS)
                    || !rateLimiter.tryAcquire("download:user:hour:" + userId, tier.perHour(), ONE_HOUR_SECONDS)) {
                throw tooFrequent();
            }
        } else if (hasIp) {
            int anonPerMin = Math.max(1, policy.standard().perMinute());
            if (!rateLimiter.tryAcquire("download:anon:min:" + clientIp, anonPerMin, ONE_MINUTE_SECONDS)) {
                throw tooFrequent();
            }
        }

        if (hasIp && !rateLimiter.tryAcquire("download:ip:hour:" + clientIp, policy.ipPerHour(), ONE_HOUR_SECONDS)) {
            throw tooFrequent();
        }
    }

    /**
     * 校验在线音视频/字幕/原图预览许可签发频率（配置值为 {@code 0} 的维度表示不限制）。
     *
     * @param userId   当前已认证用户主键；未登录访客为 {@code null}
     * @param clientIp 经受信代理解析的客户端真实 IP；为空时跳过 IP 维度
     */
    public void enforcePreview(Long userId, String clientIp) {
        DownloadPolicy policy = settings.downloadPolicy();
        boolean hasIp = clientIp != null && !clientIp.isBlank();

        if (userId != null) {
            DownloadPolicy.Tier tier = policy.previewTier(accessPasses.activePassRating(userId).isPresent());
            if (tier.perMinute() > 0
                    && !rateLimiter.tryAcquire("media-preview:user:min:" + userId, tier.perMinute(), ONE_MINUTE_SECONDS)) {
                throw previewTooFrequent();
            }
            if (tier.perHour() > 0
                    && !rateLimiter.tryAcquire("media-preview:user:hour:" + userId, tier.perHour(), ONE_HOUR_SECONDS)) {
                throw previewTooFrequent();
            }
        } else if (hasIp) {
            int anonPerMinute = policy.previewStandard().perMinute();
            if (anonPerMinute > 0
                    && !rateLimiter.tryAcquire("media-preview:anon:min:" + clientIp, anonPerMinute, ONE_MINUTE_SECONDS)) {
                throw previewTooFrequent();
            }
        }

        if (hasIp && policy.previewIpPerHour() > 0
                && !rateLimiter.tryAcquire("media-preview:ip:hour:" + clientIp, policy.previewIpPerHour(), ONE_HOUR_SECONDS)) {
            throw previewTooFrequent();
        }
    }

    private static BusinessException tooFrequent() {
        return new BusinessException(429, "下载过于频繁，请稍后再试");
    }

    private static BusinessException previewTooFrequent() {
        return new BusinessException(429, "media.preview_rate_limited", "媒体访问请求过于频繁，请稍后再试");
    }
}
