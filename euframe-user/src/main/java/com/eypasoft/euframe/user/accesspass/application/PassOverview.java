package com.eypasoft.euframe.user.accesspass.application;

import com.eypasoft.euframe.user.accesspass.domain.AccessPass;
import com.eypasoft.euframe.user.accesspass.domain.PassChange;
import com.eypasoft.euframe.user.accesspass.domain.PassMethod;
import com.eypasoft.euframe.user.accesspass.domain.PassPlan;
import com.eypasoft.euframe.user.accesspass.domain.PassRating;
import com.eypasoft.euframe.user.accesspass.domain.PlanOutcome;
import com.eypasoft.euframe.user.accesspass.domain.UnavailableReason;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * 用户中心「内容通行证」一页要的全部：自己现在的通行证，以及每一档在卖的套餐买下会怎样。
 * 会怎样由后端按当前通行证算好，页面照着写按钮与说明，不自己推演规则。
 *
 * @param pass 未撤销的那一张（可能已到期）；从没有过为空
 */
public record PassOverview(MyPass pass, List<PlanOffer> plans) {

    /** 自己的通行证。不含管理员备注与授予人：那是后台的事。 */
    public record MyPass(PassRating rating, PassMethod method, Instant grantedAt, Instant expiresAt, boolean active, String name) {

        static MyPass of(AccessPass pass, Instant now, String name) {
            return new MyPass(pass.rating(), pass.method(), pass.grantedAt(), pass.expiresAt(), pass.activeAt(now), name);
        }
    }

    /**
     * 一档套餐与买下它的结果。能买时 change 有值（resultingExpiresAt 空为永久），不能买时 unavailableReason 有值。
     *
     * @param ageAttestationRequired 兑换高级通行证时需声明已满18周岁
     * @param shortensCurrent        保留原响应协议；当前套餐恒为 false
     */
    public record PlanOffer(
            long id, String name, String description, PassRating rating, Integer durationDays,
            Long pricePoints, BigDecimal priceAmount, boolean ageAttestationRequired,
            PassChange change, Instant resultingExpiresAt, boolean shortensCurrent, UnavailableReason unavailableReason
    ) {

        static PlanOffer of(PassPlan plan, PlanOutcome outcome) {
            return switch (outcome) {
                case PlanOutcome.Available available -> offer(plan, available.change(), available.expiresAt(),
                        available.shortensCurrent(), null);
                case PlanOutcome.Unavailable unavailable -> offer(plan, null, null, false, unavailable.reason());
            };
        }

        private static PlanOffer offer(PassPlan plan, PassChange change, Instant expiresAt, boolean shortens,
                                       UnavailableReason reason) {
            return new PlanOffer(plan.id(), plan.name(), plan.description(), plan.rating(), plan.durationDays(),
                    plan.price().points(), plan.price().amount(), plan.rating().adultsOnly(),
                    change, expiresAt, shortens, reason);
        }
    }
}
