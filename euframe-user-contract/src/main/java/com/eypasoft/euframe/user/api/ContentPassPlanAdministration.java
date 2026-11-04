package com.eypasoft.euframe.user.api;

import java.math.BigDecimal;
import java.util.List;

/**
 * 内容通行证套餐的后台管理契约：用户中心卖哪几档、各自多少天、多少钱。授权（仅 ADMIN）由管理端控制器负责。
 *
 * <p>改价、改时长不影响已经卖出的：买家的到期时刻在购买时就算定了。卖出过的套餐不能删，只能下架。</p>
 */
public interface ContentPassPlanAdministration {

    /** 全部套餐（含未上架），按排序值、id 排列。套餐是运营级小数据，不分页。 */
    List<PlanView> list();

    PlanView create(PlanDraft draft);

    PlanView update(long planId, PlanDraft draft);

    /** 只删没上架、也从没卖出过的；否则 409，请改为下架。 */
    void delete(long planId);

    /**
     * 管理员填写的一档套餐。
     *
     * @param maxRating    TEEN / MATURE / ADULT
     * @param pricePoints  积分价，空为不收积分
     * @param priceAmount  余额价（元），空为不收余额；两者至少设一个
     * @param durationDays 一次购买得到的天数，空为永久
     */
    record PlanDraft(
            String name, String description, String maxRating, Integer durationDays,
            Long pricePoints, BigDecimal priceAmount, boolean listed, int sortOrder
    ) { }

    /** @param purchaseCount 卖出过几次：大于 0 时只能下架、不能删 */
    record PlanView(
            long id, String name, String description, String maxRating, Integer durationDays,
            Long pricePoints, BigDecimal priceAmount, boolean listed, int sortOrder, long purchaseCount
    ) { }
}
