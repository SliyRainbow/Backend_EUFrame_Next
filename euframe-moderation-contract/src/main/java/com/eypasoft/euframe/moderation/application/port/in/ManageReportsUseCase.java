package com.eypasoft.euframe.moderation.application.port.in;

import com.eypasoft.euframe.moderation.application.query.ReportView;

import com.eypasoft.euframe.common.model.PageResult;

/** 管理端举报处置。跨域统一队列，按目标类型与状态筛选。 */
public interface ManageReportsUseCase {

    enum Resolution { RESOLVED, DISMISSED }

    /**
     * @param status     OPEN / RESOLVED / DISMISSED；空表示全部
     * @param targetType 目标类型名；空表示全部
     */
    PageResult<ReportView.Item> list(String status, String targetType, int page, int size);

    /** 只有 OPEN 的举报可处置；重复处置抛业务异常。 */
    void handle(long reportId, Resolution resolution, String note, long operatorId);

    /** 各目标类型的待处置数量，供管理端概览与侧栏角标。 */
    ReportView.Summary summary();

    /** 当前待处置（OPEN）举报总数，仅做计数，供管理端侧栏角标使用。 */
    long countOpen();
}
