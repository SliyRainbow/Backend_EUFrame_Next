package com.eypasoft.euframe.commerce.merchant.application;

import com.eypasoft.euframe.commerce.domain.MerchantStatus;
import com.eypasoft.euframe.commerce.merchant.domain.SpendDiscount;
import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SpendDiscountServiceTest {

    private static final long MERCHANT = 11L;
    private static final long SHOPKEEPER = 31L;
    private static final long SUSPENDED = 12L;
    private static final long SUSPENDED_KEEPER = 32L;
    private static final long STRANGER = 99L;
    private static final Instant NOW = Instant.parse("2026-10-20T08:00:00Z");

    private final InMemorySpendDiscounts discounts = new InMemorySpendDiscounts();
    private final SpendDiscountService service = discounts.service(new MerchantStorageStub(MERCHANT, SHOPKEEPER)
            .withShop(SUSPENDED, SUSPENDED_KEEPER, MerchantStatus.SUSPENDED), Clock.fixed(NOW, ZoneOffset.UTC));

    private static SpendDiscount campaign(Instant startsAt, Instant endsAt) {
        return new SpendDiscount(List.of(new SpendDiscount.Tier(new BigDecimal("100"), new BigDecimal("10"))),
                startsAt, endsAt);
    }

    @Test
    void theShopkeeperReplacesTheWholeCampaign() {
        service.save(SHOPKEEPER, campaign(null, null));
        SpendDiscount replaced = new SpendDiscount(List.of(
                new SpendDiscount.Tier(new BigDecimal("50"), new BigDecimal("5")),
                new SpendDiscount.Tier(new BigDecimal("200"), new BigDecimal("30"))), null, NOW.plusSeconds(3600));

        service.save(SHOPKEEPER, replaced);

        assertThat(service.mine(SHOPKEEPER)).contains(replaced);
        assertThat(service.discountsOf(List.of(MERCHANT, SUSPENDED))).containsOnlyKeys(MERCHANT);
    }

    @Test
    void buyersOnlySeeACampaignThatIsRunning() {
        service.save(SHOPKEEPER, campaign(NOW.plusSeconds(60), null));
        // 店主看得到还没开始的；店面上还不显示
        assertThat(service.mine(SHOPKEEPER)).isPresent();
        assertThat(service.activeOf(MERCHANT)).isEmpty();

        service.save(SHOPKEEPER, campaign(NOW.minusSeconds(60), null));
        assertThat(service.activeOf(MERCHANT)).isPresent();
        assertThat(service.activeOf(404L)).isEmpty();
    }

    @Test
    void aCampaignThatIsAlreadyOverIsRefused() {
        assertThatThrownBy(() -> service.save(SHOPKEEPER, campaign(NOW.minusSeconds(3600), NOW)))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getMessageKey()).isEqualTo("commerce.spend_discount.already_over"));
        assertThat(service.mine(SHOPKEEPER)).isEmpty();
    }

    @Test
    void withdrawingEndsTheCampaign() {
        service.save(SHOPKEEPER, campaign(null, null));

        service.cancel(SHOPKEEPER);

        assertThat(service.mine(SHOPKEEPER)).isEmpty();
        assertThat(service.activeOf(MERCHANT)).isEmpty();
    }

    @Test
    void onlyAShopThatIsStillSellingChangesItsCampaign() {
        // 满减是卖价的一部分：暂停的店能看、不能改（与运费、改商品同一规则）
        assertThat(service.mine(SUSPENDED_KEEPER)).isEmpty();
        assertThatThrownBy(() -> service.save(SUSPENDED_KEEPER, campaign(null, null)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("不可经营");
        assertThatThrownBy(() -> service.cancel(SUSPENDED_KEEPER))
                .isInstanceOf(BusinessException.class).hasMessageContaining("不可经营");
        assertThatThrownBy(() -> service.save(STRANGER, campaign(null, null))).isInstanceOf(BusinessException.class);
    }
}
