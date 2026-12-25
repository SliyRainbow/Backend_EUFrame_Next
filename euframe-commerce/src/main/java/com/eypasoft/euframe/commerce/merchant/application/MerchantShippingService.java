package com.eypasoft.euframe.commerce.merchant.application;

import com.eypasoft.euframe.commerce.merchant.application.port.out.ShippingPolicyPersistencePort;
import com.eypasoft.euframe.commerce.merchant.domain.ShippingPolicy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

/**
 * 店铺的运费：店主设自己店的，下单与店面按店查（没设过的按包邮）。
 *
 * <p>运费只在后端算：下单与结算报价走同一段（见 {@code CheckoutService}），店面展示也从这里取
 * （{@link ShopOffersService}），前端不另写一套规则。</p>
 */
@Service
public class MerchantShippingService {

    private final ShippingPolicyPersistencePort policies;
    private final MerchantWorkspaceService workspace;

    public MerchantShippingService(ShippingPolicyPersistencePort policies, MerchantWorkspaceService workspace) {
        this.policies = policies;
        this.workspace = workspace;
    }

    /** 店主看自己店的运费设置。 */
    @Transactional(readOnly = true)
    public ShippingPolicy mine(long userId) {
        return policyOf(workspace.requireMerchant(userId).id());
    }

    /**
     * 整份替换。已经下了的单不受影响：运费在开单那一刻就算进了订单。
     * 运费是卖价的一部分，与改商品同一规则：暂停、关闭的店只能看不能改。
     */
    @Transactional
    public ShippingPolicy save(long userId, ShippingPolicy policy) {
        return policies.save(workspace.requireActiveMerchant(userId).id(), policy);
    }

    /** 某家店的运费；没设过就是包邮。 */
    @Transactional(readOnly = true)
    public ShippingPolicy policyOf(long merchantId) {
        return policies.findByMerchant(merchantId).orElse(ShippingPolicy.FREE);
    }

    /** 一批店的运费，一次查齐；每家店都有一份（没设过的是包邮）。 */
    @Transactional(readOnly = true)
    public Map<Long, ShippingPolicy> policiesOf(Collection<Long> merchantIds) {
        Map<Long, ShippingPolicy> found = policies.findByMerchants(merchantIds);
        Map<Long, ShippingPolicy> complete = new HashMap<>();
        for (Long merchantId : merchantIds) {
            complete.put(merchantId, found.getOrDefault(merchantId, ShippingPolicy.FREE));
        }
        return complete;
    }
}
