package com.eypasoft.euframe.config;

import com.eypasoft.euframe.message.notification.application.NotificationService;
import com.eypasoft.euframe.moderation.application.port.out.ModerationNotificationPort;
import org.springframework.stereotype.Component;

import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;

/**
 * 治理域（举报处置、禁言/解除禁言、处罚申诉审核）→ 用户的站内系统通知桥接；
 * moderation 模块自身不依赖 message 模块，主事务提交后在独立事务中落库。
 *
 * <p>所有通知均以系统身份发出（actorId = null），不暴露内部审核员身份，
 * 并在 payload 中附带 {@code link=/account/moderation} 以供前端直达治理中心。</p>
 */
@Component
public class ModerationNotificationAdapter implements ModerationNotificationPort {

    static final String ACCOUNT_MODERATION_LINK = "/account/moderation";
    private static final DateTimeFormatter SUMMARY_TIME_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC);

    private final NotificationService notifications;
    private final AfterCommitSideEffects sideEffects;

    public ModerationNotificationAdapter(NotificationService notifications, AfterCommitSideEffects sideEffects) {
        this.notifications = notifications;
        this.sideEffects = sideEffects;
    }

    @Override
    public void publishReportHandled(ReportHandledNotice notice) {
        sideEffects.run("moderation-report-notification", () -> recordReportHandled(notice));
    }

    @Override
    public void publishSanctionMuted(SanctionMutedNotice notice) {
        sideEffects.run("moderation-sanction-mute-notification", () -> recordSanctionMuted(notice));
    }

    @Override
    public void publishSanctionUnmuted(SanctionUnmutedNotice notice) {
        sideEffects.run("moderation-sanction-unmute-notification", () -> recordSanctionUnmuted(notice));
    }

    @Override
    public void publishAppealHandled(AppealHandledNotice notice) {
        sideEffects.run("moderation-appeal-notification", () -> recordAppealHandled(notice));
    }

    private void recordReportHandled(ReportHandledNotice notice) {
        boolean resolved = "RESOLVED".equals(notice.resolution());
        String summary = resolved ? "您提交的举报已受理并完成处置" : "您提交的举报经核实暂不构成违规，已驳回";
        if (notice.handleNote() != null && !notice.handleNote().isBlank()) {
            summary = summary + "：" + notice.handleNote();
        }
        Map<String, String> payload = new HashMap<>();
        payload.put("link", ACCOUNT_MODERATION_LINK);
        payload.put("section", "reports");
        payload.put("reportId", Long.toString(notice.reportId()));
        payload.put("targetType", notice.targetType());
        payload.put("targetId", Long.toString(notice.targetId()));
        payload.put("reason", notice.reason());
        payload.put("status", notice.resolution());
        payload.put("summary", summary);
        if (notice.handleNote() != null && !notice.handleNote().isBlank()) {
            payload.put("handleNote", notice.handleNote());
        }
        notifications.record(
                notice.reporterId(),
                "MODERATION_REPORT_" + notice.resolution(),
                null,
                "REPORT",
                Long.toString(notice.reportId()),
                payload,
                "moderation:report:" + notice.reportId() + ":" + notice.resolution());
    }

    private void recordSanctionMuted(SanctionMutedNotice notice) {
        boolean permanent = notice.expiresAt() == null;
        StringBuilder summary = new StringBuilder("您因违反社区规范被施加禁言处罚");
        if (notice.reason() != null && !notice.reason().isBlank()) {
            summary.append("（原因：").append(notice.reason()).append("）");
        }
        summary.append(permanent ? "，有效期：永久" : "，截止时间：" + SUMMARY_TIME_FORMAT.format(notice.expiresAt()));

        Map<String, String> payload = new HashMap<>();
        payload.put("link", ACCOUNT_MODERATION_LINK);
        payload.put("section", "sanctions");
        payload.put("sanctionId", Long.toString(notice.sanctionId()));
        payload.put("sanctionType", notice.sanctionType());
        payload.put("permanent", Boolean.toString(permanent));
        payload.put("summary", summary.toString());
        if (notice.reason() != null && !notice.reason().isBlank()) {
            payload.put("reason", notice.reason());
        }
        if (notice.expiresAt() != null) {
            payload.put("expiresAt", notice.expiresAt().toString());
        }
        notifications.record(
                notice.userId(),
                "MODERATION_SANCTION_MUTED",
                null,
                "SANCTION",
                Long.toString(notice.sanctionId()),
                payload,
                "moderation:sanction:mute:" + notice.sanctionId());
    }

    private void recordSanctionUnmuted(SanctionUnmutedNotice notice) {
        Map<String, String> payload = new HashMap<>();
        payload.put("link", ACCOUNT_MODERATION_LINK);
        payload.put("section", "sanctions");
        payload.put("sanctionType", notice.sanctionType());
        payload.put("summary", "您的禁言处罚已解除，现已恢复正常发言权限");
        if (notice.sanctionId() > 0) {
            payload.put("sanctionId", Long.toString(notice.sanctionId()));
        }
        if (notice.reason() != null && !notice.reason().isBlank()) {
            payload.put("reason", notice.reason());
        }
        String targetId = notice.sanctionId() > 0 ? Long.toString(notice.sanctionId()) : Long.toString(notice.userId());
        String dedupeKey = notice.sanctionId() > 0 ? "moderation:sanction:unmute:" + notice.sanctionId() : null;
        notifications.record(
                notice.userId(),
                "MODERATION_SANCTION_UNMUTED",
                null,
                "SANCTION",
                targetId,
                payload,
                dedupeKey);
    }

    private void recordAppealHandled(AppealHandledNotice notice) {
        boolean approved = "APPROVED".equals(notice.decision());
        String summary;
        if (approved) {
            summary = notice.sanctionLifted() ? "您的处罚申诉已通过，相关处罚已解除" : "您的处罚申诉已审核通过";
        } else {
            summary = "您的处罚申诉未通过审核";
        }
        if (notice.reviewNote() != null && !notice.reviewNote().isBlank()) {
            summary = summary + "：" + notice.reviewNote();
        }
        Map<String, String> payload = new HashMap<>();
        payload.put("link", ACCOUNT_MODERATION_LINK);
        payload.put("section", "sanctions");
        payload.put("appealId", Long.toString(notice.appealId()));
        payload.put("sanctionId", Long.toString(notice.sanctionId()));
        payload.put("status", notice.decision());
        payload.put("sanctionLifted", Boolean.toString(notice.sanctionLifted()));
        payload.put("summary", summary);
        if (notice.reviewNote() != null && !notice.reviewNote().isBlank()) {
            payload.put("reviewNote", notice.reviewNote());
        }
        notifications.record(
                notice.userId(),
                "MODERATION_APPEAL_" + notice.decision(),
                null,
                "SANCTION_APPEAL",
                Long.toString(notice.appealId()),
                payload,
                "moderation:appeal:" + notice.appealId() + ":" + notice.decision());
    }
}
