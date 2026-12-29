package com.eypasoft.euframe.moderation.application.query;

import java.time.Instant;
import java.util.Map;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;

/** 管理端读模型。 */
public final class ReportView {

    private ReportView() { }

    /**
     * @param targetExcerpt 目标摘要；目标已被删除/注销时为空
     * @param targetLink    站内跳转路径；无处可跳时为空串
     * @param targetMissing 目标已不存在——处置人据此知道"内容已经没了"
     */
    public record Item(
            @JsonSerialize(using = com.fasterxml.jackson.databind.ser.std.ToStringSerializer.class) long id,
            String targetType,
            @JsonSerialize(using = com.fasterxml.jackson.databind.ser.std.ToStringSerializer.class) long targetId,
            String targetExcerpt,
            String targetLink,
            boolean targetMissing,
            /**
             * 被举报内容的作者（USER 类型举报时就是被举报人本人）；目标已删除时为 null。
             * 管理端据此在处置时一键禁言，不必再去业务页面翻是谁发的。
             */
            @JsonSerialize(using = com.fasterxml.jackson.databind.ser.std.ToStringSerializer.class) Long targetAuthorId,
            String targetAuthorName,
            /** 该作者当前是否处于禁言中，避免管理员重复处置。 */
            boolean targetAuthorMuted,
            @JsonSerialize(using = com.fasterxml.jackson.databind.ser.std.ToStringSerializer.class) long reporterId,
            String reporterName,
            String reason,
            String detail,
            String status,
            @JsonSerialize(using = com.fasterxml.jackson.databind.ser.std.ToStringSerializer.class) Long handledBy,
            String handledByName,
            String handledNote,
            Instant handledAt,
            Instant createdAt
    ) { }

    /**
     * 用户侧「我的举报」读模型；不暴露内部审核员身份。
     */
    public record MyItem(
            @JsonSerialize(using = com.fasterxml.jackson.databind.ser.std.ToStringSerializer.class) long id,
            String targetType,
            @JsonSerialize(using = com.fasterxml.jackson.databind.ser.std.ToStringSerializer.class) long targetId,
            String targetExcerpt,
            String targetLink,
            boolean targetMissing,
            String reason,
            String detail,
            String status,
            String handleNote,
            Instant createdAt,
            Instant handledAt
    ) { }

    /** @param openByTargetType 目标类型 → 待处置数；没有待处置的类型不出现在 map 里 */
    public record Summary(long openTotal, Map<String, Long> openByTargetType) {
        public Summary {
            openByTargetType = Map.copyOf(openByTargetType);
        }
    }
}
