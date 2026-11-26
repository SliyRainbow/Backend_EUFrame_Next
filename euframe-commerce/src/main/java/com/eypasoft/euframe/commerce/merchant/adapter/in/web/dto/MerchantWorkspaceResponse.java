package com.eypasoft.euframe.commerce.merchant.adapter.in.web.dto;

import com.eypasoft.euframe.commerce.merchant.application.MerchantDirectory;
import com.eypasoft.euframe.commerce.merchant.application.MerchantWorkspaceService;
import com.eypasoft.euframe.commerce.merchant.domain.Merchant;

/**
 * 商户工作台的店铺身份及经营能力响应。
 *
 * @param logoUrl              店铺自定义头像；未设置时为 {@code null}
 * @param avatarUrl            生效展示头像（优先自定义头像，否则回退至店主个人头像）
 * @param requireProductReview 当前站点是否开启商品上架与图文修改审核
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
        boolean canFulfilOrders,
        boolean requireProductReview
) {
    public static MerchantWorkspaceResponse of(MerchantWorkspaceService.Workspace workspace, boolean requireProductReview) {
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
                merchant.canFulfilOrders(),
                requireProductReview);
    }
}
