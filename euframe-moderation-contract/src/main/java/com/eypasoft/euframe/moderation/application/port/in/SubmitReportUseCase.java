package com.eypasoft.euframe.moderation.application.port.in;

import com.eypasoft.euframe.moderation.domain.ReportTargetType;


/** 用户侧举报入口；处置在 {@link ManageReportsUseCase}。 */
public interface SubmitReportUseCase {

    /** 举报原因白名单，管理端按原因聚类。 */
    java.util.Set<String> REASONS = java.util.Set.of("SPAM", "ABUSE", "ILLEGAL", "PORN", "OTHER");

    /**
     * 幂等：同一举报人对同一目标已有未处置举报时静默合并（不报错、不重复落行），
     * 避免连点刷出一堆重复工单。
     */
    void submit(long reporterId, ReportTargetType targetType, long targetId, String reason, String detail);
}
