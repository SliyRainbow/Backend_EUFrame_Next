package com.eypasoft.euframe.user.accesspass.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.user.accesspass.domain.PassChange;
import com.eypasoft.euframe.user.accesspass.domain.PassPlan;
import com.eypasoft.euframe.user.accesspass.domain.PassPurchase;
import com.eypasoft.euframe.user.accesspass.domain.PassRating;
import com.eypasoft.euframe.user.api.ContentPassPlanAdministration.PlanDraft;
import com.eypasoft.euframe.user.api.ContentPassPlanAdministration.PlanView;
import com.eypasoft.euframe.user.ledger.domain.WalletCharge;
import com.eypasoft.euframe.user.ledger.domain.WalletPrice;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/** 后台管理套餐：支持 TEEN 全年龄会员与 ADULT 成人分级、自定义名称与时长（含永久），同一分级同一时长仅一档在售。 */
class ContentPassPlanServiceTest {

    private final InMemoryAccessPasses store = new InMemoryAccessPasses();
    private final ContentPassPlanService plans = new ContentPassPlanService(store);

    @Test
    void plansPreserveCustomNameRatingAndDurationInOrder() {
        PlanView teenYear = plans.create(draft("全年龄会员年卡", "TEEN", 365, true, 2));
        PlanView adultMonth = plans.create(draft("高级通行证月卡", "ADULT", 30, true, 1));
        sell(teenYear);
        sell(teenYear);

        assertThat(plans.list()).extracting(PlanView::name, PlanView::maxRating, PlanView::purchaseCount)
                .containsExactly(tuple("高级通行证月卡", "ADULT", 0L), tuple("全年龄会员年卡", "TEEN", 2L));
        assertThat(adultMonth.pricePoints()).isEqualTo(500L);
        assertThat(adultMonth.priceAmount()).isNull();
    }

    @Test
    void createAndUpdateRejectBalancePricingAndListNullsLegacyPriceAmount() {
        PlanView created = plans.create(draft("积分月卡", "ADULT", 30, true, 0));

        assertRefused(() -> plans.create(new PlanDraft("余额月卡", null, "ADULT", 30, 500L, new BigDecimal("6.00"), true, 1)),
                400, "wallet.payment_method_unavailable");
        assertRefused(() -> plans.create(new PlanDraft("纯余额月卡", null, "ADULT", 30, null, new BigDecimal("6.00"), true, 1)),
                400, "wallet.payment_method_unavailable");
        assertRefused(() -> plans.update(created.id(), new PlanDraft("改余额", null, "ADULT", 30, 500L, new BigDecimal("6.00"), true, 0)),
                400, "wallet.payment_method_unavailable");

        store.save(new PassPlan(PassPlan.UNSAVED_ID, "遗留套餐", null, PassRating.ADULT, 90,
                new WalletPrice(1200L, new BigDecimal("18.00")), true, 2));
        assertThat(plans.list()).allSatisfy(plan -> assertThat(plan.priceAmount()).isNull());
    }

    @Test
    void supportsPermanentAndCustomDurationsWhileGuardingDuplicateListedSlots() {
        PlanView month = plans.create(draft("全年龄月卡", "TEEN", 30, true, 0));
        PlanView adultSameDuration = plans.create(draft("成人月卡", "ADULT", 30, true, 1));
        assertThat(adultSameDuration.durationDays()).isEqualTo(30);

        assertRefused(() -> plans.create(draft("重复全年龄月卡", "TEEN", 30, true, 2)),
                409, "content_pass.plan_duration_exists");

        PlanView permanent = plans.update(month.id(), draft("全年龄永久卡", "TEEN", null, true, 3));
        assertThat(permanent.durationDays()).isNull();
        assertThat(permanent.name()).isEqualTo("全年龄永久卡");

        assertRefused(() -> plans.update(999L, draft("x", "ADULT", 30, false, 0)), 404, "content_pass.plan_not_found");
        assertRefused(() -> plans.create(draft("x", "GENERAL", 30, false, 0)), 400, "content_pass.plan_rating_invalid");
        assertRefused(() -> plans.create(draft("x", "ADULT", 0, false, 0)), 400, "content_pass.plan_duration_invalid");
        assertRefused(() -> plans.create(draft("x", "ADULT", 3651, false, 0)), 400, "content_pass.plan_duration_invalid");
    }

    @Test
    void onlyAnUnlistedPlanNobodyBoughtCanBeDeleted() {
        PlanView listed = plans.create(draft("在卖的", "ADULT", 30, true, 0));
        PlanView sold = plans.create(draft("卖过的", "ADULT", 30, false, 1));
        PlanView draftOnly = plans.create(draft("草稿", "ADULT", 30, false, 2));
        sell(sold);

        assertRefused(() -> plans.delete(listed.id()), 409, "content_pass.plan_listed");
        assertRefused(() -> plans.delete(sold.id()), 409, "content_pass.plan_sold");
        plans.delete(draftOnly.id());
        assertThat(store.findById(draftOnly.id())).isEmpty();
        assertRefused(() -> plans.delete(draftOnly.id()), 404, "content_pass.plan_not_found");
    }

    private void sell(PlanView plan) {
        store.save(new PassPurchase(PassPurchase.UNSAVED_ID, "P" + System.nanoTime(), 7L, plan.id(), plan.name(),
                PassRating.valueOf(plan.maxRating()), plan.durationDays(),
                WalletCharge.ofPoints(500), PassChange.GRANT, null, true, "key-" + System.nanoTime(), Instant.EPOCH));
    }

    private static PlanDraft draft(String name, String rating, Integer days, boolean listed, int sortOrder) {
        return new PlanDraft(name, null, rating, days, 500L, null, listed, sortOrder);
    }

    private static void assertRefused(Runnable action, int status, String messageKey) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BusinessException.class, e -> {
            assertThat(e.getStatus()).isEqualTo(status);
            assertThat(e.getMessageKey()).isEqualTo(messageKey);
        });
    }
}
