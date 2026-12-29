package com.eypasoft.euframe.moderation.application.port.out;

import java.time.Instant;

/**
 * 治理域站内系统通知出站端口；moderation 模块不直接依赖 message 模块，
 * 由 euframe-server 中的适配器在主事务提交后异步/独立事务落库。
 */
public interface ModerationNotificationPort {

    ModerationNotificationPort NOOP = new ModerationNotificationPort() {
        @Override
        public void publishReportHandled(ReportHandledNotice notice) { }

        @Override
        public void publishSanctionMuted(SanctionMutedNotice notice) { }

        @Override
        public void publishSanctionUnmuted(SanctionUnmutedNotice notice) { }

        @Override
        public void publishAppealHandled(AppealHandledNotice notice) { }
    };

    void publishReportHandled(ReportHandledNotice notice);

    void publishSanctionMuted(SanctionMutedNotice notice);

    void publishSanctionUnmuted(SanctionUnmutedNotice notice);

    void publishAppealHandled(AppealHandledNotice notice);

    record ReportHandledNotice(
            long reporterId,
            long reportId,
            String targetType,
            long targetId,
            String reason,
            String resolution,
            String handleNote
    ) { }

    record SanctionMutedNotice(
            long userId,
            long sanctionId,
            String sanctionType,
            String reason,
            Instant expiresAt
    ) { }

    record SanctionUnmutedNotice(
            long userId,
            long sanctionId,
            String sanctionType,
            String reason
    ) { }

    record AppealHandledNotice(
            long userId,
            long appealId,
            long sanctionId,
            String decision,
            String reviewNote,
            boolean sanctionLifted
    ) { }
}
