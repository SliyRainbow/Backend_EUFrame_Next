package com.eypasoft.euframe.content.application.port.in;

import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.content.domain.model.ContentRating;

/**
 * 统一解析查看者可访问的最高内容分级。
 *
 * <p>游客及无有效高级通行证的用户可访问 MATURE 及以下内容；管理员、审核员和有效通行证持有者
 * 可访问 ADULT。信息流、搜索、详情和媒体入口均通过本契约取得分级上限。</p>
 */
public interface GetViewerContentRatingUseCase {

    /** @param viewer 当前请求的主体，未登录传 {@code null} */
    ContentRating viewerRating(AuthenticatedAccount viewer);
}
