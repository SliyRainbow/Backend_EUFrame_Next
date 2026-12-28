package com.eypasoft.euframe.commerce.merchant.adapter.out.persistence;

import com.eypasoft.euframe.commerce.merchant.application.port.out.SpendDiscountPersistencePort;
import com.eypasoft.euframe.commerce.merchant.domain.SpendDiscount;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * 店铺满减存储端口的 JPA 实现。职责只有实体与领域互转。
 *
 * <p>档位整份替换：先批量删掉旧档位（立即执行），再写新档位——同一门槛不会撞主键。
 * 删除整份满减时档位随外键 ON DELETE CASCADE 一起没。</p>
 */
@Component
class JpaSpendDiscountStorageAdapter implements SpendDiscountPersistencePort {

    private final SpendDiscountRepository discounts;
    private final SpendDiscountTierRepository tiers;
    private final Clock clock;

    @Autowired
    JpaSpendDiscountStorageAdapter(SpendDiscountRepository discounts, SpendDiscountTierRepository tiers) {
        this(discounts, tiers, Clock.systemUTC());
    }

    JpaSpendDiscountStorageAdapter(SpendDiscountRepository discounts, SpendDiscountTierRepository tiers, Clock clock) {
        this.discounts = discounts;
        this.tiers = tiers;
        this.clock = clock;
    }

    @Override
    public Optional<SpendDiscount> findByMerchant(long merchantId) {
        return Optional.ofNullable(findByMerchants(List.of(merchantId)).get(merchantId));
    }

    @Override
    public Map<Long, SpendDiscount> findByMerchants(Collection<Long> merchantIds) {
        if (merchantIds.isEmpty()) return Map.of();
        List<Long> ids = merchantIds.stream().distinct().toList();
        Map<Long, List<SpendDiscount.Tier>> tiersByMerchant = tiers
                .findByMerchantIdInOrderByMerchantIdAscThresholdAmountAsc(ids).stream()
                .collect(Collectors.groupingBy(SpendDiscountTierEntity::getMerchantId, Collectors.mapping(
                        tier -> new SpendDiscount.Tier(tier.getThresholdAmount(), tier.getDiscountAmount()),
                        Collectors.toUnmodifiableList())));
        Map<Long, SpendDiscount> found = new HashMap<>();
        for (SpendDiscountEntity entity : discounts.findAllById(ids)) {
            List<SpendDiscount.Tier> campaignTiers = tiersByMerchant.get(entity.getMerchantId());
            // 档位与表头同一事务写入；只剩表头只可能是手工改库——当作没设，而不是让这家店结算不了
            if (campaignTiers == null) continue;
            found.put(entity.getMerchantId(),
                    new SpendDiscount(campaignTiers, entity.getStartsAt(), entity.getEndsAt()));
        }
        return found;
    }

    @Override
    public SpendDiscount save(long merchantId, SpendDiscount discount) {
        SpendDiscountEntity entity = discounts.findById(merchantId).orElseGet(() -> new SpendDiscountEntity(merchantId));
        entity.apply(discount.startsAt(), discount.endsAt(), clock.instant());
        discounts.saveAndFlush(entity);
        tiers.deleteByMerchant(merchantId);
        tiers.saveAllAndFlush(discount.tiers().stream()
                .map(tier -> new SpendDiscountTierEntity(merchantId, tier.threshold(), tier.discount())).toList());
        return discount;
    }

    @Override
    public void deleteByMerchant(long merchantId) {
        discounts.findById(merchantId).ifPresent(discounts::delete);
    }
}
