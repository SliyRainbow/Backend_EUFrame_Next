package com.eypasoft.euframe.commerce.product.application;

import com.eypasoft.euframe.commerce.domain.MerchantStatus;
import com.eypasoft.euframe.commerce.domain.ProductStatus;
import com.eypasoft.euframe.commerce.merchant.application.port.out.MerchantPersistencePort;
import com.eypasoft.euframe.commerce.merchant.domain.Merchant;
import com.eypasoft.euframe.commerce.product.application.port.out.ProductPersistencePort;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.user.api.UserCommerceStatisticsProvider;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CommerceUserStatisticsServiceTest {

    private final ProductFavoriteService favorites = mock(ProductFavoriteService.class);
    private final MerchantPersistencePort merchants = mock(MerchantPersistencePort.class);
    private final ProductPersistencePort products = mock(ProductPersistencePort.class);
    private final RuntimeSettingsProvider settings = mock(RuntimeSettingsProvider.class);
    private final CommerceUserStatisticsService service =
            new CommerceUserStatisticsService(favorites, merchants, products, settings);

    @Test
    void returnsStorefrontSummaryForActiveMerchantWithListedProductCount() {
        when(settings.mallEnabled()).thenReturn(true);
        Merchant active = new Merchant(101L, 7L, "彩虹谷精品店", "简介", null, MerchantStatus.ACTIVE, "standard");
        when(merchants.findByOwner(7L)).thenReturn(Optional.of(active));
        when(products.countByMerchantAndStatus(101L, ProductStatus.LISTED)).thenReturn(5L);

        Optional<UserCommerceStatisticsProvider.StorefrontSummary> result = service.publicStorefront(7L);

        assertThat(result).contains(new UserCommerceStatisticsProvider.StorefrontSummary(101L, "彩虹谷精品店", 5L));
    }

    @Test
    void returnsEmptyForNonMerchantOrSuspendedOrClosedMerchant() {
        when(settings.mallEnabled()).thenReturn(true);
        when(merchants.findByOwner(10L)).thenReturn(Optional.empty());
        when(merchants.findByOwner(11L)).thenReturn(Optional.of(
                new Merchant(201L, 11L, "暂停店", null, null, MerchantStatus.SUSPENDED, "standard")));
        when(merchants.findByOwner(12L)).thenReturn(Optional.of(
                new Merchant(202L, 12L, "关闭店", null, null, MerchantStatus.CLOSED, "standard")));

        assertThat(service.publicStorefront(10L)).isEmpty();
        assertThat(service.publicStorefront(11L)).isEmpty();
        assertThat(service.publicStorefront(12L)).isEmpty();
        assertThat(service.publicStorefront(null)).isEmpty();
        assertThat(service.publicStorefront(0L)).isEmpty();
        verify(products, never()).countByMerchantAndStatus(201L, ProductStatus.LISTED);
        verify(products, never()).countByMerchantAndStatus(202L, ProductStatus.LISTED);
    }

    @Test
    void returnsEmptyWhenMallIsDisabled() {
        when(settings.mallEnabled()).thenReturn(false);

        assertThat(service.publicStorefront(7L)).isEmpty();
        verify(merchants, never()).findByOwner(7L);
    }
}
