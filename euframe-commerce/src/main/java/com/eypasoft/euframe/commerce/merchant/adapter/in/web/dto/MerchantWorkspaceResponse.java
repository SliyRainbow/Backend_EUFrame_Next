package com.eypasoft.euframe.commerce.merchant.adapter.in.web.dto;

import com.eypasoft.euframe.commerce.merchant.application.MerchantDirectory;
import com.eypasoft.euframe.commerce.merchant.application.MerchantWorkspaceService;
import com.eypasoft.euframe.commerce.merchant.domain.Merchant;

/**
 * 商户工作台的店铺身份及操作能力。
 *
 * <p>操作能力由 {@link Merchant} 判定：{@code active} 表示可经营，{@code canFulfilOrders} 表示可履约。
 * 暂停经营的店铺仍须处理已付款订单；收款账户通过单独用例提供。</p>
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
