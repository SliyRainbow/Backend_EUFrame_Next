package com.eypasoft.euframe.user.accesspass.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.user.accesspass.application.port.out.PassPlanPersistencePort;
import com.eypasoft.euframe.user.accesspass.domain.PassPlan;
import com.eypasoft.euframe.user.accesspass.domain.PassRating;
import com.eypasoft.euframe.user.api.ContentPassPlanAdministration;
import com.eypasoft.euframe.user.ledger.domain.WalletPrice;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/** 通行证套餐的后台管理：支持全年龄会员通行证（TEEN）与成人通行证（ADULT）及自定义时长、永久套餐配置。 */
@Service
public class ContentPassPlanService implements ContentPassPlanAdministration {

    private final PassPlanPersistencePort plans;

    public ContentPassPlanService(PassPlanPersistencePort plans) {
        this.plans = plans;
    }

    @Override
    @Transactional(readOnly = true)
    public List<PlanView> list() {
        List<PassPlan> all = plans.findAll();
        Map<Long, Long> sold = plans.countPurchases(all.stream().map(PassPlan::id).toList());
        return all.stream().map(plan -> view(plan, sold.getOrDefault(plan.id(), 0L))).toList();
    }

    @Override
    @Transactional
    public PlanView create(PlanDraft draft) {
        PassPlan candidate = build(PassPlan.UNSAVED_ID, draft);
        requireAvailableSlot(PassPlan.UNSAVED_ID, candidate);
        return view(plans.save(candidate), 0L);
    }

    @Override
    @Transactional
    public PlanView update(long planId, PlanDraft draft) {
        plans.findById(planId).orElseThrow(ContentPassPlanService::notFound);
        PassPlan candidate = build(planId, draft);
        requireAvailableSlot(planId, candidate);
        PassPlan saved = plans.save(candidate);
        return view(saved, plans.countPurchases(List.of(planId)).getOrDefault(planId, 0L));
    }

    /**
     * 只删没上架、也从没卖出过的。先下架再删，买的人就不会撞上一档正在消失的套餐；
     * 卖出过的有购买记录引用着，只能一直下架（库里的外键也会拒绝）。
     */
    @Override
    @Transactional
    public void delete(long planId) {
        PassPlan plan = plans.findById(planId).orElseThrow(ContentPassPlanService::notFound);
        if (plan.listed()) {
            throw new BusinessException(409, "content_pass.plan_listed", "请先下架再删除");
        }
        if (!plans.countPurchases(List.of(planId)).isEmpty()) {
            throw new BusinessException(409, "content_pass.plan_sold", "这档套餐已经卖出过，只能下架");
        }
        plans.delete(planId);
    }

    private static PassPlan build(long id, PlanDraft draft) {
        if (draft == null) throw new BusinessException(400, "content_pass.plan_required", "请填写套餐信息");
        if (draft.priceAmount() != null) {
            throw new BusinessException(400, "wallet.payment_method_unavailable", "内容通行证仅支持积分定价，不支持余额定价");
        }
        PassRating rating = PassRating.parse(draft.maxRating())
                .orElseThrow(() -> new BusinessException(400, "content_pass.plan_rating_invalid", "通行证分级无效，请选择全年龄会员或成人分级"));
        return new PassPlan(
                id,
                draft.name(),
                draft.description(),
                rating,
                draft.durationDays(),
                new WalletPrice(draft.pricePoints(), null),
                draft.listed(),
                draft.sortOrder()
        );
    }

    private void requireAvailableSlot(long id, PassPlan candidate) {
        if (candidate.listed() && plans.findListed().stream()
                .anyMatch(plan -> plan.id() != id
                        && plan.rating() == candidate.rating()
                        && Objects.equals(plan.durationDays(), candidate.durationDays()))) {
            throw new BusinessException(409, "content_pass.plan_duration_exists", "同一分级下该时长已有在售套餐，请修改现有套餐");
        }
    }

    private static PlanView view(PassPlan plan, long purchaseCount) {
        return new PlanView(plan.id(), plan.name(), plan.description(), plan.rating().name(), plan.durationDays(),
                plan.price().points(), null, plan.listed(), plan.sortOrder(), purchaseCount);
    }

    private static BusinessException notFound() {
        return new BusinessException(404, "content_pass.plan_not_found", "套餐不存在");
    }
}
