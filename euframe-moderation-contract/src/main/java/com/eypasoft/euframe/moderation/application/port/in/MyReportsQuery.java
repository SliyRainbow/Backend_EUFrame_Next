package com.eypasoft.euframe.moderation.application.port.in;

import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.moderation.application.query.ReportView;

/** 用户侧「我的举报」只读查询。 */
public interface MyReportsQuery {

    /**
     * 分页查询当前用户提交的举报记录，不暴露内部审核员信息。
     *
     * @param reporterId 当前登录用户 ID
     * @param status     OPEN / RESOLVED / DISMISSED；空表示全部
     * @param page       1-based 页码
     * @param size       每页条数
     */
    PageResult<ReportView.MyItem> listMine(long reporterId, String status, int page, int size);
}
