package com.eypasoft.euframe.user.api;

import java.util.Optional;

/**
 * 个人资料需要的商城统计。用户域持有契约，商城域提供实现
 * （与 {@link UserContentStatisticsProvider}、{@link UserForumStatisticsProvider} 同一模式）。
 *
 * <p>只放「个人资料要展示」的数字与公开店铺入口摘要。订单量、消费额这类经营数据不属于这里——
 * 那是商户后台与平台后台的事，混进个人资料会让这个契约随商城需求无限膨胀。</p>
 */
public interface UserCommerceStatisticsProvider {

    /** 该用户收藏的商品数；已下架的商品不计入——收藏者看不到的东西不该出现在他的收藏数里。 */
    long favoriteProductCount(Long userId);

    /**
     * 该用户当前对外开放营业的店铺摘要；未开店、店铺暂停/关停或商城关闭时返回空。
     */
    default Optional<StorefrontSummary> publicStorefront(Long userId) {
        return Optional.empty();
    }

    /** 公开个人资料上展示的创作者店铺摘要。 */
    record StorefrontSummary(long merchantId, String shopName, long activeProductCount) { }
}
