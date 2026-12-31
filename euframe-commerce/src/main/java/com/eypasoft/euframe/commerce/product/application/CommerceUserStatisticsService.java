package com.eypasoft.euframe.commerce.product.application;

import com.eypasoft.euframe.commerce.domain.ProductStatus;
import com.eypasoft.euframe.commerce.merchant.application.port.out.MerchantPersistencePort;
import com.eypasoft.euframe.commerce.merchant.domain.Merchant;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductPersistencePort;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.user.api.UserCommerceStatisticsProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/**
 * 商城向用户域提供的统计与公开店铺摘要。
 *
 * <p>与 forum 的 {@code ForumUserStatisticsService} 同构：契约在 user-contract，
 * 实现留在自己的模块里，用户域只依赖接口——个人资料要多一个数字或店铺摘要时，
 * 不需要让 user 反过来认识 commerce 的任何内部类型。</p>
 */
@Service
public class CommerceUserStatisticsService implements UserCommerceStatisticsProvider {

    private final ProductFavoriteService favorites;
    private final MerchantPersistencePort merchants;
    private final ProductPersistencePort products;
    private final RuntimeSettingsProvider runtimeSettings;

    public CommerceUserStatisticsService(ProductFavoriteService favorites) {
        this(favorites, null, null, RuntimeSettingsProvider.DEFAULTS);
    }

    @Autowired
    public CommerceUserStatisticsService(ProductFavoriteService favorites,
                                         MerchantPersistencePort merchants,
                                         ProductPersistencePort products,
                                         RuntimeSettingsProvider runtimeSettings) {
        this.favorites = favorites;
        this.merchants = merchants;
        this.products = products;
        this.runtimeSettings = runtimeSettings == null ? RuntimeSettingsProvider.DEFAULTS : runtimeSettings;
    }

    @Override
    @Transactional(readOnly = true)
    public long favoriteProductCount(Long userId) {
        if (userId == null || userId <= 0) return 0;
        return favorites.countMine(userId);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<StorefrontSummary> publicStorefront(Long userId) {
        if (userId == null || userId <= 0 || merchants == null || products == null || !runtimeSettings.mallEnabled()) {
            return Optional.empty();
        }
        return merchants.findByOwner(userId)
                .filter(Merchant::isActive)
                .map(merchant -> new StorefrontSummary(
                        merchant.id(),
                        merchant.displayName(),
                        products.countByMerchantAndStatus(merchant.id(), ProductStatus.LISTED)));
    }
}
