package com.eypasoft.euframe.commerce.order.application;

import com.eypasoft.euframe.commerce.order.application.port.out.OrderPersistencePort;
import com.eypasoft.euframe.commerce.order.domain.OrderLine;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.commerce.product.application.port.out.ContactOrderLookupPort;
import org.springframework.stereotype.Service;

import java.util.Objects;
import java.util.Optional;

/**
 * 为店铺客服上下文提供订单成交快照投影，避免商品域反向依赖订单域。
 */
@Service
public class OrderContactLookupService implements ContactOrderLookupPort {
    private final OrderPersistencePort orders;

    public OrderContactLookupService(OrderPersistencePort orders) {
        this.orders = orders;
    }

    @Override
    public Optional<ContactOrderSnapshot> findById(long orderId) {
        return orders.findById(orderId).map(OrderContactLookupService::toSnapshot);
    }

    private static ContactOrderSnapshot toSnapshot(ShopOrder order) {
        var lines = order.lines();
        String coverUrl = lines.stream()
                .map(OrderLine::imageUrl)
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
        String firstTitle = lines.getFirst().productTitle();
        String summaryTitle = lines.size() == 1 ? firstTitle : firstTitle + " 等 " + lines.size() + " 件商品";
        return new ContactOrderSnapshot(
                order.id(),
                order.orderNo(),
                order.buyerUserId(),
                order.merchantId(),
                order.status(),
                coverUrl,
                summaryTitle);
    }
}
