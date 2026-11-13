package com.eypasoft.euframe.moderation.domain;

import java.util.Optional;
import java.util.Locale;

/**
 * 可被举报的目标类型。
 *
 * 新增类型时：这里加枚举值 + 对应域实现一个 {@code ReportTargetResolver}，
 * 举报中心与管理端无需改动（V20 的 CHECK 约束也要同步放行）。
 */
public enum ReportTargetType {
    /** content 域的作品（视频/音乐/图集/游戏/文学） */
    ARTICLE,
    /** forum 域的主题帖 */
    TOPIC,
    /** forum 域的回复（含楼中楼） */
    REPLY,
    /** interaction 域的作品评论 */
    COMMENT,
    /** identity 域的用户本身（头像、简介、持续骚扰等） */
    USER;

    public static Optional<ReportTargetType> parse(String raw) {
        if (raw == null || raw.isBlank()) return Optional.empty();
        try {
            return Optional.of(valueOf(raw.trim().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException unknown) {
            return Optional.empty();
        }
    }
}
