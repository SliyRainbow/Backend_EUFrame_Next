package com.eypasoft.euframe.commerce.aftersale.application;

import com.eypasoft.euframe.commerce.aftersale.application.port.out.AfterSalePersistencePort;
import com.eypasoft.euframe.commerce.aftersale.domain.AfterSale;
import com.eypasoft.euframe.commerce.order.application.port.out.AfterSalePort;
import org.springframework.stereotype.Component;

/** 订单发货前问售后：这张单的售后挡不挡发货（规则在 {@link AfterSale#holdsShipment}）。 */
@Component
class AfterSaleShippingGuard implements AfterSalePort {

    private final AfterSalePersistencePort afterSales;

    AfterSaleShippingGuard(AfterSalePersistencePort afterSales) {
        this.afterSales = afterSales;
    }

    @Override
    public boolean blocksShipping(long orderId) {
        return afterSales.findOpenByOrder(orderId).map(AfterSale::holdsShipment).orElse(false);
    }

    @Override
    public boolean hasOpenAfterSale(long orderId) {
        return afterSales.findOpenByOrder(orderId).isPresent();
    }
}
