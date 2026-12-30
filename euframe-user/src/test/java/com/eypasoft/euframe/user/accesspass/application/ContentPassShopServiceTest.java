package com.eypasoft.euframe.user.accesspass.application;

import com.eypasoft.euframe.user.accesspass.application.port.out.PassPurchaseHistoryPort;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.user.accesspass.application.ContentPassShopService.PurchaseCommand;
import com.eypasoft.euframe.user.accesspass.domain.AccessPass;
import com.eypasoft.euframe.user.accesspass.domain.PassChange;
import com.eypasoft.euframe.user.accesspass.domain.PassMethod;
import com.eypasoft.euframe.user.accesspass.domain.PassPlan;
import com.eypasoft.euframe.user.accesspass.domain.PassRating;
import com.eypasoft.euframe.user.accesspass.domain.UnavailableReason;
import com.eypasoft.euframe.user.ledger.application.RecordingWalletPayment;
import com.eypasoft.euframe.user.ledger.application.WalletCheckout;
import com.eypasoft.euframe.user.ledger.domain.WalletAsset;
import com.eypasoft.euframe.user.ledger.domain.WalletPrice;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 在用户中心买通行证：扣多少只认库里的标价，确认价对不上一分不扣；同一个幂等键只成交一次；
 * 新开、续期、升级按规则改原来那张，不能买的说清为什么；成人分级要声明成年，生日说没满的不卖；
 * 会让买家少一段时间的升级要他明确同意；钱不够什么都不留下。
 */
class ContentPassShopServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-05T08:00:00Z");
    private static final long BUYER = 7L;

    private final InMemoryAccessPasses store = new InMemoryAccessPasses();
    private final RecordingWalletPayment wallet = new RecordingWalletPayment();
    private final ContentPassShopService shop = new ContentPassShopService(store, store, store, store,
            new WalletCheckout(wallet), new FixedBusinessClock(NOW), org.mockito.Mockito.mock(PassPurchaseHistoryPort.class));

    @Test
    void theOverviewShowsAllListedPlansAndMarksHigherTierHeldAsUnavailable() {
        PassPlan month = plan("Premium", PassRating.ADULT, 30, true, 0);
        PassPlan temporary = plan("Temporary", PassRating.ADULT, 15, true, 1);
        PassPlan teenVip = plan("VIP", PassRating.TEEN, 30, true, 2);
        own(PassRating.ADULT, NOW.plus(Duration.ofDays(10)));
        PassOverview overview = shop.overviewOf(BUYER);
        assertThat(overview.plans()).extracting(PassOverview.PlanOffer::id)
                .containsExactly(month.id(), temporary.id(), teenVip.id());
        assertThat(overview.plans().get(0).change()).isEqualTo(PassChange.EXTEND);
        assertThat(overview.plans().get(0).ageAttestationRequired()).isTrue();
        assertThat(overview.plans().get(2).unavailableReason()).isEqualTo(UnavailableReason.HIGHER_RATING_HELD);
        assertThat(overview.plans().get(2).ageAttestationRequired()).isFalse();
    }

    @Test
    void someoneKnownToBeUnderEighteenCanBuyAllAgesVipButNotAdultPlans() {
        plan("Premium", PassRating.ADULT, 30, true, 0);
        PassPlan vip = plan("VIP", PassRating.TEEN, 30, true, 1);
        store.bornOn(BUYER, LocalDate.of(2010, 1, 1));
        assertThat(shop.overviewOf(BUYER).plans()).extracting(PassOverview.PlanOffer::unavailableReason)
                .containsExactly(UnavailableReason.UNDER_AGE, null);
        PassPurchaseReceipt receipt = shop.purchase(BUYER, buy(vip, WalletAsset.POINTS, "500", "minor-vip", false, false));
        assertThat(receipt.change()).isEqualTo(PassChange.GRANT);
    }

    @Test
    void aFirstPurchaseChargesTheListedPriceAndOpensThePass() {
        PassPlan month = plan("成人月卡", PassRating.ADULT, 30, true, 0);

        PassPurchaseReceipt receipt = shop.purchase(BUYER, buy(month, WalletAsset.POINTS, "500", "key-1", false, true));

        assertThat(receipt.change()).isEqualTo(PassChange.GRANT);
        assertThat(receipt.expiresAt()).isEqualTo(NOW.plus(Duration.ofDays(30)));
        assertThat(receipt.paidPoints()).isEqualTo(500L);
        assertThat(receipt.purchaseNo()).startsWith("P20261005080000").hasSize(23);
        assertThat(wallet.debits()).singleElement().satisfies(debit -> {
            assertThat(debit.asset()).isEqualTo("POINTS");
            assertThat(debit.amount()).isEqualByComparingTo("500");
            assertThat(debit.businessType()).isEqualTo("CONTENT_PASS_PURCHASE");
            assertThat(debit.businessKey()).isEqualTo(receipt.purchaseNo());
            assertThat(debit.description()).isEqualTo("购买内容通行证「成人月卡」");
        });
        assertThat(store.findCurrent(BUYER)).hasValueSatisfying(pass -> {
            assertThat(pass.rating()).isEqualTo(PassRating.ADULT);
            assertThat(pass.method()).isEqualTo(PassMethod.PURCHASE);
            assertThat(pass.grantedBy()).isNull();
            assertThat(pass.expiresAt()).isEqualTo(NOW.plus(Duration.ofDays(30)));
            assertThat(pass.note()).isEqualTo("购买「成人月卡」（" + receipt.purchaseNo() + "）");
        });
        assertThat(store.purchases()).singleElement().satisfies(purchase -> {
            assertThat(purchase.ageAttested()).isTrue();
            assertThat(purchase.rating()).isEqualTo(PassRating.ADULT);
            assertThat(purchase.durationDays()).isEqualTo(30);
        });
        assertThat(store.locks()).containsExactly(BUYER);
    }

    @Test
    void buyingTheSameRatingAgainExtendsTheSameRow() {
        AccessPass current = own(PassRating.ADULT, NOW.plus(Duration.ofDays(5)));
        PassPlan month = plan("成人月卡", PassRating.ADULT, 30, true, 0);

        PassPurchaseReceipt receipt = shop.purchase(BUYER, buy(month, WalletAsset.POINTS, "500", "key-1", false, true));

        assertThat(receipt.change()).isEqualTo(PassChange.EXTEND);
        assertThat(receipt.paidPoints()).isEqualTo(500L);
        assertThat(receipt.paidAmount()).isNull();
        assertThat(store.findCurrent(BUYER)).hasValueSatisfying(pass -> {
            assertThat(pass.id()).isEqualTo(current.id());
            assertThat(pass.expiresAt()).isEqualTo(NOW.plus(Duration.ofDays(35)));
        });
    }

    @Test
    void balancePaymentIsRejectedEvenWhenLegacyPriceAmountExistsAndOverviewNullsPriceAmount() {
        PassPlan legacy = plan("遗留余额标价套餐", PassRating.ADULT, 30, true, 0);

        PassOverview overview = shop.overviewOf(BUYER);
        assertThat(overview.plans()).singleElement().satisfies(offer -> {
            assertThat(offer.pricePoints()).isEqualTo(500L);
            assertThat(offer.priceAmount()).isNull();
        });

        assertRefused(() -> shop.purchase(BUYER, buy(legacy, WalletAsset.BALANCE, "6.00", "key-balance", false, true)),
                400, "wallet.payment_method_unavailable");
        assertRefused(() -> shop.purchase(BUYER, buy(legacy, null, "500", "key-null-method", false, true)),
                400, "wallet.payment_method_unavailable");
        assertThat(wallet.debits()).isEmpty();
        assertThat(store.findCurrent(BUYER)).isEmpty();
        assertThat(store.purchases()).isEmpty();
    }

    @Test
    void aTemporaryPlanExtendsTheRemainingPremiumTime() {
        own(PassRating.ADULT, NOW.plus(Duration.ofDays(300)));
        PassPlan temporary = plan("Temporary", PassRating.ADULT, 15, true, 0);
        PassPurchaseReceipt receipt = shop.purchase(BUYER, buy(temporary, WalletAsset.POINTS, "500", "key-1", false, true));
        assertThat(receipt.change()).isEqualTo(PassChange.EXTEND);
        assertThat(receipt.expiresAt()).isEqualTo(NOW.plus(Duration.ofDays(315)));
    }

    @Test
    void whatTheRulesForbidIsRefusedWithoutCharging() {
        own(PassRating.ADULT, null);
        PassPlan adult = plan("成人月卡", PassRating.ADULT, 30, true, 0);
        PassPlan teen = plan("青少年月卡", PassRating.TEEN, 30, true, 1);

        assertRefused(() -> shop.purchase(BUYER, buy(adult, WalletAsset.POINTS, "500", "key-1", false, true)),
                409, "content_pass.already_permanent");
        assertRefused(() -> shop.purchase(BUYER, buy(teen, WalletAsset.POINTS, "500", "key-2", false, false)),
                409, "content_pass.higher_rating_held");
        assertThat(wallet.debits()).isEmpty();
        assertThat(store.purchases()).isEmpty();
    }

    @Test
    void adultRatingsNeedAnAttestationAndAreNeverSoldToAKnownMinor() {
        PassPlan adult = plan("成人月卡", PassRating.ADULT, 30, true, 0);

        assertRefused(() -> shop.purchase(BUYER, buy(adult, WalletAsset.POINTS, "500", "key-1", false, false)),
                400, "content_pass.age_attestation_required");
        store.bornOn(BUYER, LocalDate.of(2008, 10, 6));
        // 2026-10-05 时还差一天满 18：声明了也不卖
        assertRefused(() -> shop.purchase(BUYER, buy(adult, WalletAsset.POINTS, "500", "key-2", false, true)),
                403, "content_pass.under_age");
        store.bornOn(BUYER, LocalDate.of(2008, 10, 5));
        assertThat(shop.purchase(BUYER, buy(adult, WalletAsset.POINTS, "500", "key-3", false, true)).change())
                .isEqualTo(PassChange.GRANT);
        assertThat(wallet.debits()).hasSize(1);
    }

    @Test
    void theSameIdempotencyKeyGetsTheFirstPurchaseBack() {
        PassPlan month = plan("成人月卡", PassRating.ADULT, 30, true, 0);
        PassPlan year = plan("成人年卡", PassRating.ADULT, 365, true, 1);
        PassPurchaseReceipt first = shop.purchase(BUYER, buy(month, WalletAsset.POINTS, "500", "key-1", false, true));

        assertThat(shop.purchase(BUYER, buy(month, WalletAsset.POINTS, "500", "key-1", false, true))).isEqualTo(first);
        assertThat(wallet.debits()).hasSize(1);
        assertThat(store.findCurrent(BUYER).map(AccessPass::expiresAt)).contains(NOW.plus(Duration.ofDays(30)));
        assertRefused(() -> shop.purchase(BUYER, buy(year, WalletAsset.POINTS, "500", "key-1", false, true)),
                409, "content_pass.idempotency_conflict");
        assertRefused(() -> shop.purchase(BUYER, buy(month, WalletAsset.BALANCE, "6", "key-1", false, true)),
                409, "content_pass.idempotency_conflict");
    }

    @Test
    void aPriceThatMovedOrAPlanNoLongerForSaleIsRefusedWithoutCharging() {
        PassPlan month = plan("成人月卡", PassRating.ADULT, 30, true, 0);
        PassPlan hidden = plan("下架的", PassRating.ADULT, 30, false, 1);

        assertRefused(() -> shop.purchase(BUYER, buy(month, WalletAsset.POINTS, "400", "key-1", false, true)),
                409, "content_pass.price_changed");
        assertRefused(() -> shop.purchase(BUYER, buy(month, WalletAsset.POINTS, null, "key-2", false, true)),
                409, "content_pass.price_changed");
        assertRefused(() -> shop.purchase(BUYER, buy(hidden, WalletAsset.POINTS, "500", "key-3", false, true)),
                404, "content_pass.plan_not_found");
        assertThat(wallet.debits()).isEmpty();
        assertThat(store.findCurrent(BUYER)).isEmpty();
    }

    @Test
    void notEnoughMoneyLeavesThePassAndTheRecordsUntouched() {
        PassPlan month = plan("成人月卡", PassRating.ADULT, 30, true, 0);
        wallet.runOutOfMoney();

        assertRefused(() -> shop.purchase(BUYER, buy(month, WalletAsset.POINTS, "500", "key-1", false, true)),
                400, "wallet.balance_insufficient");
        assertThat(store.findCurrent(BUYER)).isEmpty();
        assertThat(store.purchases()).isEmpty();
    }

    private PassPlan plan(String name, PassRating rating, Integer days, boolean listed, int sortOrder) {
        return store.save(new PassPlan(PassPlan.UNSAVED_ID, name, null, rating, days,
                new WalletPrice(500L, new BigDecimal("6.00")), listed, sortOrder));
    }

    private AccessPass own(PassRating rating, Instant expiresAt) {
        return store.save(new AccessPass(AccessPass.UNSAVED_ID, BUYER, rating, PassMethod.ADMIN_GRANT, 1L,
                NOW.minus(Duration.ofDays(20)), expiresAt, null));
    }

    private static PurchaseCommand buy(PassPlan plan, WalletAsset asset, String confirmed, String key,
                                       boolean acceptShorter, boolean adult) {
        return new PurchaseCommand(plan.id(), asset, confirmed == null ? null : new BigDecimal(confirmed),
                acceptShorter, adult, key);
    }

    private static void assertRefused(Runnable action, int status, String messageKey) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BusinessException.class, e -> {
            assertThat(e.getStatus()).isEqualTo(status);
            assertThat(e.getMessageKey()).isEqualTo(messageKey);
        });
    }
}
