package com.eypasoft.euframe.commerce.merchant.application;

/**
 * 店铺名片：商品、购物车、订单上标注的「由谁售出」。
 *
 * @param avatarUrl 店铺头像。店铺自己设了就用自己的，没设时用店主的个人头像；
 *                  两者都没有（或地址不安全）时为 null，由展示层画首字头像
 */
public record MerchantSummary(long id, String displayName, String avatarUrl, boolean active) {
}
