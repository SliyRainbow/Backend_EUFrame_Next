package com.eypasoft.euframe.commerce.merchant.domain;

import com.eypasoft.euframe.commerce.domain.MerchantStatus;
import com.eypasoft.euframe.common.exception.BusinessException;

/**
 * 商户主体：一家店。
 *
 * <p>与 {@link NewMerchant} 的分工是「开店意图」与「已开的店」——前者是审核通过那一刻
 * 交给持久化的一组参数，后者是此后可读可改的实体。</p>
 *
 * <p>不可变：改店铺资料在应用层是「取出 → 造一份新的 → 存回」。店主改资料（{@link #withProfile}）
 * 与平台处置（{@link #withStatus}、{@link #withTier}）是两个入口，存回时也走两条路，谁也改不到对方的字段。</p>
 */
public record Merchant(
        long id,
        long ownerUserId,
        String displayName,
        String summary,
        String logoUrl,
        MerchantStatus status,
        String tierCode
) {
    public static final int DISPLAY_NAME_MAX_LENGTH = 80;
    public static final int SUMMARY_MAX_LENGTH = 300;
    public static final int LOGO_URL_MAX_LENGTH = 500;

    public Merchant {
        if (id <= 0) throw new IllegalArgumentException("merchant id must be positive");
        if (ownerUserId <= 0) throw new IllegalArgumentException("ownerUserId must be positive");
        displayName = requireName(displayName);
        summary = optional(summary, SUMMARY_MAX_LENGTH, "commerce.merchant.summary_too_long", "店铺简介过长");
        logoUrl = optional(logoUrl, LOGO_URL_MAX_LENGTH, "commerce.merchant.logo_url_too_long", "店铺头像地址过长");
        if (status == null) throw new IllegalArgumentException("status is required");
        if (tierCode == null || tierCode.isBlank()) throw new IllegalArgumentException("tierCode is required");
    }

    /** 店主改店铺资料。分级与状态是平台的事，这里改不到。 */
    public Merchant withProfile(String displayName, String summary, String logoUrl) {
        return new Merchant(id, ownerUserId, displayName, summary, logoUrl, status, tierCode);
    }

    /** 平台处置：暂停、恢复或关店。迁移规则见 {@link MerchantStatus#canBecome}。 */
    public Merchant withStatus(MerchantStatus target) {
        if (!status.canBecome(target)) {
            throw new BusinessException(409, "commerce.merchant.invalid_transition", "店铺当前状态不能这样处置");
        }
        return new Merchant(id, ownerUserId, displayName, summary, logoUrl, target, tierCode);
    }

    /** 平台处置：调整抽成分级。关闭的店不再调整。 */
    public Merchant withTier(String targetTierCode) {
        if (status == MerchantStatus.CLOSED) {
            throw new BusinessException(409, "commerce.merchant.invalid_transition", "店铺已关闭，不能调整分级");
        }
        if (tierCode.equals(targetTierCode)) {
            throw new BusinessException(400, "commerce.merchant.tier_unchanged", "店铺已经是这个分级");
        }
        return new Merchant(id, ownerUserId, displayName, summary, logoUrl, status, targetTierCode);
    }

    /** 店铺是否还能经营（卖货、改商品）。被平台暂停或关闭的店仍能进后台查看。 */
    public boolean isActive() {
        return status == MerchantStatus.ACTIVE;
    }

    /** 还能不能履约（发货、售后）：暂停的店仍要把已付款的单完成，关闭的店不能。 */
    public boolean canFulfilOrders() {
        return status.canFulfilOrders();
    }

    /**
     * 这家店能不能把东西卖给这位买家：店要在营业，买家也不能是店主自己——
     * 自己下单、自己评价，就是在给自家商品刷销量和好评。
     */
    public void requireCanSellTo(long buyerUserId) {
        if (!isActive()) {
            throw new BusinessException(409, "commerce.merchant.not_trading", "「" + displayName + "」暂停营业，无法下单");
        }
        if (ownerUserId == buyerUserId) {
            throw new BusinessException(403, "commerce.order.own_shop", "不能购买自己店铺的商品");
        }
    }

    private static String requireName(String value) {
        String trimmed = value == null ? "" : value.strip();
        if (trimmed.isEmpty()) {
            throw new BusinessException(400, "commerce.merchant.name_required", "店铺名称不能为空");
        }
        if (trimmed.length() > DISPLAY_NAME_MAX_LENGTH) {
            throw new BusinessException(400, "commerce.merchant.name_too_long",
                    "店铺名称最多 " + DISPLAY_NAME_MAX_LENGTH + " 字");
        }
        return trimmed;
    }

    private static String optional(String value, int maxLength, String messageKey, String message) {
        if (value == null) return null;
        String trimmed = value.strip();
        if (trimmed.isEmpty()) return null;
        if (trimmed.length() > maxLength) {
            throw new BusinessException(400, messageKey, message);
        }
        return trimmed;
    }
}
