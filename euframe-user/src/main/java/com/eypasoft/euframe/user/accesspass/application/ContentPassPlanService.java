package com.eypasoft.euframe.user.accesspass.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.user.accesspass.application.port.out.PassPlanStoragePort;
import com.eypasoft.euframe.user.accesspass.domain.PassPlan;
import com.eypasoft.euframe.user.accesspass.domain.PassRating;
import com.eypasoft.euframe.user.api.ContentPassPlanAdministration;
import com.eypasoft.euframe.user.ledger.domain.WalletPrice;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

/** 通行证套餐的后台管理：用户中心卖哪几档、各自多少天、多少钱。 */
@Service
public class ContentPassPlanService implements ContentPassPlanAdministration {

    private final PassPlanStoragePort plans;

    public ContentPassPlanService(PassPlanStoragePort plans) {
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
        requireAvailableDuration(PassPlan.UNSAVED_ID, draft);
        return view(plans.save(build(PassPlan.UNSAVED_ID, draft)), 0L);
    }

    @Override
    @Transactional
    public PlanView update(long planId, PlanDraft draft) {
        plans.findById(planId).orElseThrow(ContentPassPlanService::notFound);
        requireAvailableDuration(planId, draft);
        PassPlan saved = plans.save(build(planId, draft));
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
        if (!"ADULT".equals(draft.maxRating()) || (!Integer.valueOf(15).equals(draft.durationDays())
                && !Integer.valueOf(30).equals(draft.durationDays()))) {
            throw new BusinessException(400, "content_pass.plan_duration_invalid", "高级通行证仅支持30天或15天套餐");
        }
        String name = draft.durationDays() == 15 ? "临时高级通行证" : "高级通行证";
        return new PassPlan(id, name, draft.description(), PassRating.ADULT,
                draft.durationDays(), new WalletPrice(draft.pricePoints(), draft.priceAmount()), draft.listed(),
                draft.sortOrder());
    }

    private void requireAvailableDuration(long id, PlanDraft draft) {
        if (draft != null && draft.listed() && plans.findListed().stream()
                .anyMatch(plan -> plan.id() != id && java.util.Objects.equals(plan.durationDays(), draft.durationDays()))) {
            throw new BusinessException(409, "content_pass.plan_duration_exists", "该时长已有在售套餐，请修改现有套餐");
        }
    }

    private static PlanView view(PassPlan plan, long purchaseCount) {
        return new PlanView(plan.id(), plan.name(), plan.description(), plan.rating().name(), plan.durationDays(),
                plan.price().points(), plan.price().amount(), plan.listed(), plan.sortOrder(), purchaseCount);
    }

    private static BusinessException notFound() {
        return new BusinessException(404, "content_pass.plan_not_found", "套餐不存在");
    }
}
