package com.eypasoft.euframe.commerce.merchant.domain;

import com.eypasoft.euframe.commerce.common.CommerceTextRules;

/**
 * 店铺的对外身份：申请时填写，通过后原样成为商户展示信息。
 *
 * <p>做成值对象而不是两个散落的 String：入驻申请与商户主体对「店铺名合法性」的要求
 * 是同一条，写两遍必然分叉。长度上限与 {@code commerce.merchant_application} /
 * {@code commerce.merchant} 的列宽一致——在这里报可读的业务错误，而不是让超长值
 * 一路走到数据库抛出截断异常。</p>
 *
 * @param shopName         店铺名称
 * @param intendedProducts 希望销售的商品，当前为自由文本
 */
public record ShopProfile(String shopName, String intendedProducts) {

    public static final int SHOP_NAME_MAX_LENGTH = 80;
    public static final int INTENDED_PRODUCTS_MAX_LENGTH = 1000;

    public ShopProfile {
        shopName = CommerceTextRules.requireText(shopName, SHOP_NAME_MAX_LENGTH,
                "commerce.merchant.shop_name_required", "店铺名称不能为空",
                "commerce.merchant.shop_name_too_long", "店铺名称过长");
        intendedProducts = CommerceTextRules.requireText(intendedProducts, INTENDED_PRODUCTS_MAX_LENGTH,
                "commerce.merchant.intended_products_required", "请填写希望销售的商品",
                "commerce.merchant.intended_products_too_long", "经营品类描述过长");
    }
}
