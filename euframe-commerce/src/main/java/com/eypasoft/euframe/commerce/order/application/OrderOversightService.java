package com.eypasoft.euframe.commerce.order.application;

import com.eypasoft.euframe.commerce.application.port.in.OrderView;
import com.eypasoft.euframe.commerce.application.port.in.OverseeOrdersUseCase;
import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.merchant.application.MerchantDirectory;
import com.eypasoft.euframe.commerce.merchant.application.MerchantSummary;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderStoragePort;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/** 管理后台的订单总览。只读：店铺名片一页一次批量取，不逐单查。 */
@Service
public class OrderOversightService implements OverseeOrdersUseCase {

    private final OrderStoragePort orders;
    private final MerchantDirectory merchants;

    public OrderOversightService(OrderStoragePort orders, MerchantDirectory merchants) {
        this.orders = orders;
        this.merchants = merchants;
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<OrderView> list(OrderStatus status, Long merchantId, PageWindow window) {
        PageResult<ShopOrder> page = merchantId == null
                ? orders.findAll(status, window)
                : orders.findByMerchant(merchantId, status, window);
        Map<Long, MerchantSummary> sellers = merchants.summariesOf(
                page.content().stream().map(ShopOrder::merchantId).distinct().toList());
        return page.map(order -> OrderViews.of(order, sellers.get(order.merchantId())));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<OrderView> findByOrderNo(String orderNo) {
        if (orderNo == null || orderNo.isBlank()) return Optional.empty();
        return orders.findByOrderNo(orderNo.strip()).map(this::toView);
    }

    @Override
    @Transactional(readOnly = true)
    public OrderView get(long orderId) {
        return toView(find(orderId));
    }

    @Override
    @Transactional(readOnly = true)
    public List<OrderEventView> timeline(long orderId) {
        find(orderId);
        return orders.findEvents(orderId).stream()
                .map(event -> new OrderEventView(event.from(), event.to(), event.actor().name(), event.actorId(),
                        event.note(), event.createdAt()))
                .toList();
    }

    private ShopOrder find(long orderId) {
        return orders.findById(orderId).orElseThrow(() ->
                new BusinessException(404, "commerce.order.not_found", "订单不存在"));
    }

    private OrderView toView(ShopOrder order) {
        return OrderViews.of(order, merchants.summaryOf(order.merchantId()).orElse(null));
    }
}
