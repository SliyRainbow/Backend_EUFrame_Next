package com.eypasoft.euframe.moderation.application.query;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;

import java.time.Instant;

/** 处罚记录与申诉读模型。 */
public final class SanctionAppealView {

    private SanctionAppealView() { }

    /** 用户侧处罚记录附带的最新申诉摘要（不暴露审核员身份）。 */
    public record AppealSummary(
            @JsonSerialize(using = ToStringSerializer.class) long id,
            String status,
            String reason,
            String reviewNote,
            Instant createdAt,
            Instant reviewedAt
    ) { }

    /** 用户侧「我的处罚」列表项（不暴露内部处置人身份）。 */
    public record MySanctionItem(
            @JsonSerialize(using = ToStringSerializer.class) long id,
            String type,
            String reason,
            Instant startsAt,
            Instant expiresAt,
            Instant revokedAt,
            boolean active,
            String latestAppealStatus,
            AppealSummary latestAppeal
    ) { }

    /** 用户侧申诉提交结果（不暴露审核员身份）。 */
    public record MyAppealItem(
            @JsonSerialize(using = ToStringSerializer.class) long id,
            @JsonSerialize(using = ToStringSerializer.class) long sanctionId,
            String reason,
            String status,
            String reviewNote,
            Instant reviewedAt,
            Instant createdAt
    ) { }

    /** 管理端申诉审核列表项。 */
    public record AdminAppealItem(
            @JsonSerialize(using = ToStringSerializer.class) long id,
            @JsonSerialize(using = ToStringSerializer.class) long sanctionId,
            @JsonSerialize(using = ToStringSerializer.class) long userId,
            String userName,
            String sanctionType,
            String sanctionReason,
            Instant sanctionStartsAt,
            Instant sanctionExpiresAt,
            Instant sanctionRevokedAt,
            boolean sanctionActive,
            String reason,
            String status,
            @JsonSerialize(using = ToStringSerializer.class) Long reviewedBy,
            String reviewedByName,
            String reviewNote,
            Instant reviewedAt,
            Instant createdAt
    ) { }
}
