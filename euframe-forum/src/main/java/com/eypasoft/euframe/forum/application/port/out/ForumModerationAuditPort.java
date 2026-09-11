package com.eypasoft.euframe.forum.application.port.out;

/** 管理端处置审计（forum.moderation_event）。调用方保证与状态变更同事务。 */
public interface ForumModerationAuditPort {
    void append(String targetType, long targetId, long operatorId, String action, String detail);
}
