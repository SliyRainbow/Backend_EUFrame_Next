package com.eypasoft.euframe.commerce.merchant.application;

import com.eypasoft.euframe.commerce.merchant.domain.ShippingPolicy;
import com.eypasoft.euframe.commerce.merchant.domain.SpendDiscount;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ShopOffersServiceTest {

    private static final long MERCHANT = 11L;
    private static final long SHOPKEEPER = 31L;
    private static final Instant NOW = Instant.parse("2026-10-20T08:00:00Z");
    private static final ShippingPolicy EIGHT = new ShippingPolicy(new BigDecimal("8"), 0L, new BigDecimal("99"), null);

    private final InMemoryShippingPolicies shipping = new InMemoryShippingPolicies();
    private final InMemorySpendDiscounts discounts = new InMemorySpendDiscounts();
    private final RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
    private ShopOffersService offers;

    @BeforeEach
    void setUp() {
        when(settings.mallEnabled()).thenReturn(true);
        MerchantStorageStub merchants = new MerchantStorageStub(MERCHANT, SHOPKEEPER);
        offers = new ShopOffersService(shipping.service(merchants),
                discounts.service(merchants, Clock.fixed(NOW, ZoneOffset.UTC)), merchants, settings);
    }

    private static SpendDiscount campaign(Instant startsAt) {
        return new SpendDiscount(List.of(new SpendDiscount.Tier(new BigDecimal("100"), new BigDecimal("10"))),
                startsAt, null);
    }

    @Test
    void aShopThatSetNothingShipsForFreeWithoutACampaign() {
        ShopOffersService.ShopOffers none = offers.offersOf(MERCHANT);

        assertThat(none.shipping()).isEqualTo(ShippingPolicy.FREE);
        assertThat(none.spendDiscount()).isNull();
    }

    @Test
    void buyersSeeTheShippingAndOnlyACampaignThatIsRunning() {
        shipping.save(MERCHANT, EIGHT);
        discounts.save(MERCHANT, campaign(NOW.plusSeconds(60)));
        assertThat(offers.offersOf(MERCHANT).spendDiscount()).isNull();

        discounts.save(MERCHANT, campaign(NOW.minusSeconds(60)));
        ShopOffersService.ShopOffers running = offers.offersOf(MERCHANT);

        assertThat(running.shipping()).isEqualTo(EIGHT);
        assertThat(running.spendDiscount()).isEqualTo(campaign(NOW.minusSeconds(60)));
    }

    @Test
    void anUnknownShopIsNotFoundAndAClosedMallShowsNothing() {
        assertThatThrownBy(() -> offers.offersOf(404L)).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getStatus()).isEqualTo(404));

        when(settings.mallEnabled()).thenReturn(false);
        assertThatThrownBy(() -> offers.offersOf(MERCHANT)).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getMessageKey()).isEqualTo("commerce.mall_disabled"));
    }
}
