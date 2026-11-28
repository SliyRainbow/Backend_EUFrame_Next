package com.eypasoft.euframe.user.accesspass.application;

import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.user.accesspass.domain.PassChange;
import com.eypasoft.euframe.user.accesspass.domain.PassPurchase;
import com.eypasoft.euframe.user.accesspass.domain.PassRating;
import com.eypasoft.euframe.user.api.ContentPassPlanAdministration.PlanDraft;
import com.eypasoft.euframe.user.api.ContentPassPlanAdministration.PlanView;
import com.eypasoft.euframe.user.ledger.domain.WalletCharge;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/** 后台管理套餐：按排序列出并带卖出次数；改价不受限；只能删没上架、没卖出过的。 */
class ContentPassPlanServiceTest {

    private final InMemoryAccessPasses store = new InMemoryAccessPasses();
    private final ContentPassPlanService plans = new ContentPassPlanService(store);

    @Test
    void plansAreListedInOrderWithHowManyTimesEachSold() {
        PlanView year = plans.create(draft("成人年卡", "ADULT", 15, true, 2));
        PlanView month = plans.create(draft("成人月卡", "ADULT", 30, true, 1));
        sell(year);
        sell(year);

        assertThat(plans.list()).extracting(PlanView::name, PlanView::purchaseCount)
                .containsExactly(tuple("高级通行证", 0L), tuple("临时高级通行证", 2L));
        assertThat(month.maxRating()).isEqualTo("ADULT");
        assertThat(month.priceAmount()).isEqualByComparingTo("6.00");
    }

    @Test
    void updatesPricesButRejectsNewRatingTiersAndUnsupportedDurations() {
        PlanView month = plans.create(draft("Premium", "ADULT", 30, true, 0));
        PlanView updated = plans.update(month.id(), draft("Temporary", "ADULT", 15, false, 3));
        assertThat(updated.durationDays()).isEqualTo(15);
        assertThat(updated.maxRating()).isEqualTo("ADULT");
        assertRefused(() -> plans.update(999L, draft("x", "ADULT", 30, false, 0)), 404, "content_pass.plan_not_found");
        assertRefused(() -> plans.create(draft("x", "TEEN", 30, false, 0)), 400, "content_pass.plan_duration_invalid");
        assertRefused(() -> plans.create(draft("x", "ADULT", 3, false, 0)), 400, "content_pass.plan_duration_invalid");
        assertRefused(() -> plans.create(draft("x", "ADULT", null, false, 0)), 400, "content_pass.plan_duration_invalid");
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
        store.save(new PassPurchase(PassPurchase.UNSAVED_ID, "P" + System.nanoTime(), 7L, plan.id(), plan.name(), PassRating.ADULT, 30,
                WalletCharge.ofPoints(500), PassChange.GRANT, null, true, "key-" + System.nanoTime(), Instant.EPOCH));
    }

    private static PlanDraft draft(String name, String rating, Integer days, boolean listed, int sortOrder) {
        return new PlanDraft(name, null, rating, days, 500L, new BigDecimal("6"), listed, sortOrder);
    }

    private static void assertRefused(Runnable action, int status, String messageKey) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BusinessException.class, e -> {
            assertThat(e.getStatus()).isEqualTo(status);
            assertThat(e.getMessageKey()).isEqualTo(messageKey);
        });
    }
}
