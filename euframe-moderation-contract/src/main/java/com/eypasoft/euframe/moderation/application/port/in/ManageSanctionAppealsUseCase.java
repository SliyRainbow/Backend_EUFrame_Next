package com.eypasoft.euframe.moderation.application.port.in;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.moderation.application.query.SanctionAppealView;

import java.util.List;

/** 用户处罚查询与申诉管理用例。 */
public interface ManageSanctionAppealsUseCase {

    enum Decision { APPROVED, REJECTED }

    /** 查询当前用户的生效及历史处罚记录（附带最新申诉状态），不暴露内部审核员。 */
    List<SanctionAppealView.MySanctionItem> listMySanctions(long userId, int limit);

    /** 提交本人处罚的申诉；非本人处罚拒绝，同一处罚同时只允许一条待审核申诉。 */
    SanctionAppealView.MyAppealItem submitAppeal(long userId, long sanctionId, String reason);

    /** 管理端分页查询处罚申诉队列；status 可为 PENDING / APPROVED / REJECTED 或空。 */
    PageResult<SanctionAppealView.AdminAppealItem> listAppeals(String status, int page, int size);

    /** 管理端审核处罚申诉；通过时可选同步解除该条处罚并通知用户。 */
    SanctionAppealView.AdminAppealItem handleAppeal(
            long appealId, Decision decision, String reviewNote, boolean liftSanction, long operatorId);
}
