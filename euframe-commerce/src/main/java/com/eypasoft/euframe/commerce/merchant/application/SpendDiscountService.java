package com.eypasoft.euframe.commerce.merchant.application;

import com.eypasoft.euframe.commerce.merchant.application.port.out.SpendDiscountPersistencePort;
import com.eypasoft.euframe.commerce.merchant.domain.SpendDiscount;
import com.eypasoft.euframe.common.exception.BusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;

/**
 * 店铺满减：店主设、改、撤；下单与结算报价按店查（是否在活动期由定价那一刻判断）。
 *
 * <p>与运费同一规则：满减是卖价的一部分，暂停、关闭的店能看不能改。</p>
 */
@Service
public class SpendDiscountService {

    private final SpendDiscountPersistencePort discounts;
    private final MerchantWorkspaceService workspace;
    private final Clock clock;

    @Autowired
    public SpendDiscountService(SpendDiscountPersistencePort discounts, MerchantWorkspaceService workspace) {
        this(discounts, workspace, Clock.systemUTC());
    }

    SpendDiscountService(SpendDiscountPersistencePort discounts, MerchantWorkspaceService workspace, Clock clock) {
        this.discounts = discounts;
        this.workspace = workspace;
        this.clock = clock;
    }

    /** 店主看自己店的满减（含还没开始、已经结束的）；没设为空。 */
    @Transactional(readOnly = true)
    public Optional<SpendDiscount> mine(long userId) {
        return discounts.findByMerchant(workspace.requireMerchant(userId).id());
    }

    /** 整份替换。结束时间若已过去就没有意义，拒收。 */
    @Transactional
    public SpendDiscount save(long userId, SpendDiscount discount) {
        long merchantId = workspace.requireActiveMerchant(userId).id();
        if (discount.endsAt() != null && !discount.endsAt().isAfter(clock.instant())) {
            throw new BusinessException(400, "commerce.spend_discount.already_over", "结束时间已经过去了");
        }
        return discounts.save(merchantId, discount);
    }

    /** 撤掉满减（提前结束）。 */
    @Transactional
    public void cancel(long userId) {
        discounts.deleteByMerchant(workspace.requireActiveMerchant(userId).id());
    }

    /** 一批店的满减（不论是否在活动期）。 */
    @Transactional(readOnly = true)
    public Map<Long, SpendDiscount> discountsOf(Collection<Long> merchantIds) {
        return discounts.findByMerchants(merchantIds);
    }

    /** 店面上此刻在进行的满减；不在活动期或没设为空。 */
    @Transactional(readOnly = true)
    public Optional<SpendDiscount> activeOf(long merchantId) {
        return discounts.findByMerchant(merchantId).filter(discount -> discount.activeAt(clock.instant()));
    }
}
