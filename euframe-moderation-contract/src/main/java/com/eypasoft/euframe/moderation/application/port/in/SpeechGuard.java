package com.eypasoft.euframe.moderation.application.port.in;

import com.eypasoft.euframe.common.exception.BusinessException;

import java.time.Duration;
import java.time.Instant;

/**
 * 发言前的禁言校验。
 *
 * 发帖 / 回帖 / 评论三处的判定与提示文案必须一致，否则用户在不同入口会收到不同说法。
 * 收在这里，各业务域一行 {@code SpeechGuard.requireCanSpeak(sanctions, userId)} 即可。
 */
public final class SpeechGuard {

    private SpeechGuard() {
    }

    /** 被禁言时抛 403 并说明剩余时长；未被禁言直接返回。 */
    public static void requireCanSpeak(UserSanctionQuery sanctions, long userId) {
        if (sanctions == null) return;
        sanctions.findActiveMute(userId).ifPresent(mute -> {
            throw new BusinessException(403, "你已被禁言" + remaining(mute.expiresAt())
                    + (mute.reason() == null || mute.reason().isBlank() ? "" : "（原因：" + mute.reason() + "）"));
        });
    }

    /**
     * 剩余时长**向上取整**。禁言 3 天的人如果马上看到「还有 2 天」会以为被少算了——
     * Duration.toDays() 是截断的，刚下的 3 天禁言只差几微秒就不足 3 天整。
     */
    private static String remaining(Instant expiresAt) {
        if (expiresAt == null) return "，如需申诉请联系管理员";
        Duration left = Duration.between(Instant.now(), expiresAt);
        if (left.isNegative() || left.isZero()) return "";
        long minutes = left.toMinutes();
        if (minutes >= 24 * 60) return "，还有 " + ceilDiv(minutes, 24 * 60) + " 天解除";
        if (minutes >= 60) return "，还有 " + ceilDiv(minutes, 60) + " 小时解除";
        return "，还有 " + Math.max(1, minutes) + " 分钟解除";
    }

    private static long ceilDiv(long value, long divisor) {
        return (value + divisor - 1) / divisor;
    }
}
