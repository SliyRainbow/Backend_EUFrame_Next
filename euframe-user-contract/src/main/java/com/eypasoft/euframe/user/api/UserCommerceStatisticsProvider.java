package com.eypasoft.euframe.user.api;

/**
 * 个人资料需要的商城统计。用户域持有契约，商城域提供实现
 * （与 {@link UserContentStatisticsProvider}、{@link UserForumStatisticsProvider} 同一模式）。
 *
 * <p>只放「个人资料要展示」的数字。订单量、消费额这类经营数据不属于这里——
 * 那是商户后台与平台后台的事，混进个人资料会让这个契约随商城需求无限膨胀。</p>
 */
public interface UserCommerceStatisticsProvider {

    /** 该用户收藏的商品数；已下架的商品不计入——收藏者看不到的东西不该出现在他的收藏数里。 */
    long favoriteProductCount(Long userId);
}
