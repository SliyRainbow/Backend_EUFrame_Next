package com.eypasoft.euframe.user.accesspass.adapter.out.persistence;

import com.eypasoft.euframe.user.accesspass.application.port.out.PassPlanPersistencePort;
import com.eypasoft.euframe.user.accesspass.domain.PassPlan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.dao.DataIntegrityViolationException;
import com.eypasoft.euframe.common.exception.BusinessException;

import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/** 通行证套餐存储端口的 JPA 实现。职责只有实体与领域互转。 */
@Component
class JpaPassPlanStorageAdapter implements PassPlanPersistencePort {

    private final PassPlanRepository plans;
    private final Clock clock;

    @Autowired
    JpaPassPlanStorageAdapter(PassPlanRepository plans) {
        this(plans, Clock.systemUTC());
    }

    JpaPassPlanStorageAdapter(PassPlanRepository plans, Clock clock) {
        this.plans = plans;
        this.clock = clock;
    }

    @Override
    public Optional<PassPlan> findById(long planId) {
        return plans.findById(planId).map(PassPlanEntity::toDomain);
    }

    @Override
    public List<PassPlan> findListed() {
        return plans.findByListedTrueOrderBySortOrderAscIdAsc().stream().map(PassPlanEntity::toDomain).toList();
    }

    @Override
    public List<PassPlan> findAll() {
        return plans.findAllByOrderBySortOrderAscIdAsc().stream().map(PassPlanEntity::toDomain).toList();
    }

    @Override
    public PassPlan save(PassPlan plan) {
        Instant now = clock.instant();
        PassPlanEntity entity = plan.id() == PassPlan.UNSAVED_ID
                ? new PassPlanEntity(now)
                : plans.findById(plan.id()).orElseThrow(() -> new IllegalStateException("plan " + plan.id() + " vanished"));
        entity.apply(plan, now);
        try {
            return plans.saveAndFlush(entity).toDomain();
        } catch (DataIntegrityViolationException conflict) {
            throw new BusinessException(409, "content_pass.plan_conflict", "套餐配置冲突，请刷新后重试");
        }
    }

    @Override
    public Map<Long, Long> countPurchases(Collection<Long> planIds) {
        if (planIds.isEmpty()) return Map.of();
        return plans.countPurchases(planIds).stream().collect(Collectors.toMap(
                PassPlanRepository.PurchaseCount::getPlanId, PassPlanRepository.PurchaseCount::getPurchases));
    }

    @Override
    public void delete(long planId) {
        plans.deleteById(planId);
    }
}
