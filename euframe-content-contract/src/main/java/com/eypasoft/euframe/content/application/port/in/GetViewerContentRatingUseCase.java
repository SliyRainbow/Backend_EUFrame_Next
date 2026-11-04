package com.eypasoft.euframe.content.application.port.in;

import com.eypasoft.euframe.common.security.AuthenticatedAccount;
import com.eypasoft.euframe.content.domain.model.ContentRating;

/**
 * 解析当前查看者的有效内容分级上限。
 *
 * <p>这是分级门禁的<b>唯一</b>判定入口：feed、搜索、详情、媒体字节、跨模块的聚合搜索
 * 都必须经由它取得上限，任何调用点不允许自行组合「角色 + 配置 + 通行证」三要素——
 * 否则规则一旦调整就会出现彼此不一致的执行点，而这是安全判定。</p>
 *
 * <p>判定规则（实现于内容模块 ViewerContentRatingService）：</p>
 * <ul>
 *   <li>未登录 → 站点配置 {@code content_policy.guestViewerRating}（缺省 GENERAL）</li>
 *   <li>ADMIN / EDITOR → ADULT（审核职责需要看到全部内容）</li>
 *   <li>已登录 → 配置 {@code content_policy.defaultViewerRating}（缺省 GENERAL）
 *       与有效通行证分级二者取高。TEEN 及以上要有通行证，登录本身不抬高分级</li>
 * </ul>
 */
public interface GetViewerContentRatingUseCase {

    /** @param viewer 当前请求的主体，未登录传 {@code null} */
    ContentRating viewerRating(AuthenticatedAccount viewer);
}
