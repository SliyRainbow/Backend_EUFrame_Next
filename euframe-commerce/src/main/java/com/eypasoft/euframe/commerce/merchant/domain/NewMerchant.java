package com.eypasoft.euframe.commerce.merchant.domain;

import java.util.Objects;

/**
 * 待开出的商户：审核通过那一刻的完整描述。
 *
 * <p>与「已存在的商户」分开建模，是因为两者的不变量不同——这里必然还没有 id，
 * 状态必然是初始的；用一个可空 id 的类同时表达两种状态，只会让每个读取方都要先判空。</p>
 *
 * @param tierCode 初始分级，决定抽成比例；由调用方给出而非硬编码在领域里，
 *                 运营可以在后台调整默认分级
 */
public record NewMerchant(long ownerUserId, String displayName, String tierCode) {

    /** 与 {@code commerce.merchant.tier_code} 的默认值一致。 */
    public static final String DEFAULT_TIER_CODE = "STANDARD";

    public NewMerchant {
        if (ownerUserId <= 0) throw new IllegalArgumentException("ownerUserId must be positive");
        displayName = Objects.requireNonNull(displayName, "displayName").strip();
        if (displayName.isEmpty()) throw new IllegalArgumentException("displayName must not be blank");
        tierCode = tierCode == null || tierCode.isBlank() ? DEFAULT_TIER_CODE : tierCode.strip();
    }

    /** 从入驻申请开户：店铺名直接沿用申请里那个，审核看到的和上线后展示的是同一个。 */
    public static NewMerchant fromApplication(MerchantApplication application) {
        return new NewMerchant(application.applicantUserId(), application.profile().shopName(), DEFAULT_TIER_CODE);
    }
}
