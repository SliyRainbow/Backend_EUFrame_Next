package com.eypasoft.euframe.commerce.merchant.application;

import com.eypasoft.euframe.commerce.merchant.application.port.out.MerchantPersistencePort;
import com.eypasoft.euframe.commerce.merchant.domain.ShippingPolicy;
import com.eypasoft.euframe.commerce.merchant.domain.SpendDiscount;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 店面上一家店的收费与优惠：运费设置与此刻在进行的满减（商品页的「运费 8 元，满 99 元包邮」「满 100 减 10」）。
 *
 * <p>与其余店面接口同一规则：商城关着不给看，店铺不存在是 404。只是展示——实际收多少由结算报价算。</p>
 */
@Service
public class ShopOffersService {

    private final MerchantShippingService shipping;
    private final SpendDiscountService spendDiscounts;
    private final MerchantPersistencePort merchants;
    private final RuntimeSettingsProvider runtimeSettings;

    public ShopOffersService(MerchantShippingService shipping, SpendDiscountService spendDiscounts,
                             MerchantPersistencePort merchants, RuntimeSettingsProvider runtimeSettings) {
        this.shipping = shipping;
        this.spendDiscounts = spendDiscounts;
        this.merchants = merchants;
        this.runtimeSettings = runtimeSettings;
    }

    @Transactional(readOnly = true)
    public ShopOffers offersOf(long merchantId) {
        if (!runtimeSettings.mallEnabled()) {
            throw new BusinessException(403, "commerce.mall_disabled", "商城暂未开放");
        }
        if (merchants.findAllByIds(List.of(merchantId)).stream().noneMatch(merchant -> merchant.isActive())) {
            throw new BusinessException(404, "commerce.merchant.not_found", "店铺不存在");
        }
        return new ShopOffers(shipping.policyOf(merchantId), spendDiscounts.activeOf(merchantId).orElse(null));
    }

    /**
     * @param shipping      运费设置；没设过的店是包邮
     * @param spendDiscount 此刻在进行的满减；没有为 null
     */
    public record ShopOffers(ShippingPolicy shipping, SpendDiscount spendDiscount) {
    }
}
