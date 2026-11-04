package com.eypasoft.euframe.commerce.product.application;

import com.eypasoft.euframe.user.api.UserCommerceStatisticsProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 商城向用户域提供的统计。
 *
 * <p>与 forum 的 {@code ForumUserStatisticsService} 同构：契约在 user-contract，
 * 实现留在自己的模块里，用户域只依赖接口——个人资料要多一个数字时，
 * 不需要让 user 反过来认识 commerce 的任何内部类型。</p>
 */
@Service
public class CommerceUserStatisticsService implements UserCommerceStatisticsProvider {

    private final ProductFavoriteService favorites;

    public CommerceUserStatisticsService(ProductFavoriteService favorites) {
        this.favorites = favorites;
    }

    @Override
    @Transactional(readOnly = true)
    public long favoriteProductCount(Long userId) {
        if (userId == null || userId <= 0) return 0;
        return favorites.countMine(userId);
    }
}
