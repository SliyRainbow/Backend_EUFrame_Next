package com.eypasoft.euframe.commerce.merchant.adapter.in.web.dto;

import com.eypasoft.euframe.commerce.merchant.application.MerchantDirectory;
import com.eypasoft.euframe.commerce.merchant.application.MerchantWorkspaceService;
import com.eypasoft.euframe.commerce.merchant.domain.Merchant;

/**
 * 商户后台的身份载荷：我的店，以及它现在能不能经营。
 *
 * <p>一家店只有店主一个管理账号，进得了后台的人什么都能管，所以不下发角色；前端据以收起操作的只有两个标记，
 * 规则都在后端（{@link Merchant}），前端不按状态自己推：</p>
 * <ul>
 *   <li>{@code active}：能不能经营——改商品、回复评价、改店铺资料。被平台暂停或关闭的店都不能。</li>
 *   <li>{@code canFulfilOrders}：能不能履约——发货、答复售后。暂停的店仍要把买家已付款的单发出去、
 *       答复售后（买家的钱在等着）；关闭的店不能，它的售后到期后按规则推进。</li>
 * </ul>
 *
 * <p>不含收款账户等敏感信息——那是单独的用例，也是单独的权限。</p>
 *
 * @param logoUrl   店铺自己设的头像；null 表示没设（店铺设置页据此决定要不要给「恢复默认」）
 * @param avatarUrl 生效的店铺头像：自己设的，否则店主的个人头像；都没有时为 null
 */
public record MerchantWorkspaceResponse(
        long merchantId,
        String displayName,
        String summary,
        String logoUrl,
        String avatarUrl,
        String status,
        String tierCode,
        boolean active,
        boolean canFulfilOrders
) {
    public static MerchantWorkspaceResponse of(MerchantWorkspaceService.Workspace workspace) {
        Merchant merchant = workspace.merchant();
        return new MerchantWorkspaceResponse(
                merchant.id(),
                merchant.displayName(),
                merchant.summary(),
                MerchantDirectory.ownAvatarOf(merchant),
                workspace.avatarUrl(),
                merchant.status().name(),
                merchant.tierCode(),
                merchant.isActive(),
                merchant.canFulfilOrders());
    }
}
