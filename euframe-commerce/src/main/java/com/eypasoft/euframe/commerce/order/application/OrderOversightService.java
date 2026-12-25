package com.eypasoft.euframe.commerce.order.application;

import com.eypasoft.euframe.commerce.application.port.in.OrderView;
import com.eypasoft.euframe.commerce.application.port.in.OverseeOrdersUseCase;
import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.merchant.application.MerchantDirectory;
import com.eypasoft.euframe.commerce.merchant.application.MerchantSummary;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderPersistencePort;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/** 管理后台的订单总览。只读：店铺名片与买家名片均按页一次批量取齐，不逐单查。 */
@Service
public class OrderOversightService implements OverseeOrdersUseCase {

    private final OrderPersistencePort orders;
    private final MerchantDirectory merchants;
    private final IdentityAccountDirectory accounts;

    public OrderOversightService(OrderPersistencePort orders, MerchantDirectory merchants,
                                 IdentityAccountDirectory accounts) {
        this.orders = orders;
        this.merchants = merchants;
        this.accounts = accounts;
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<OrderView> list(OrderStatus status, Long merchantId, PageWindow window) {
        PageResult<ShopOrder> page = merchantId == null
                ? orders.findAll(status, window)
                : orders.findByMerchant(merchantId, status, window);
        Map<Long, MerchantSummary> sellers = merchants.summariesOf(
                page.content().stream().map(ShopOrder::merchantId).distinct().toList());
        Map<Long, IdentityAccountView> buyers = resolveBuyers(page.content());
        return page.map(order -> toView(order, sellers.get(order.merchantId()), buyers.get(order.buyerUserId())));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<OrderView> findByOrderNo(String orderNo) {
        if (orderNo == null || orderNo.isBlank()) return Optional.empty();
        return orders.findByOrderNo(orderNo.strip()).map(this::toSingleView);
    }

    @Override
    @Transactional(readOnly = true)
    public OrderView get(long orderId) {
        return toSingleView(find(orderId));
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

    private Map<Long, IdentityAccountView> resolveBuyers(List<ShopOrder> items) {
        List<Long> buyerIds = items.stream().map(ShopOrder::buyerUserId).distinct().toList();
        if (buyerIds.isEmpty()) return Map.of();
        return accounts.findByIds(buyerIds);
    }

    private OrderView toSingleView(ShopOrder order) {
        MerchantSummary seller = merchants.summaryOf(order.merchantId()).orElse(null);
        IdentityAccountView buyer = resolveBuyers(List.of(order)).get(order.buyerUserId());
        return toView(order, seller, buyer);
    }

    private static OrderView toView(ShopOrder order, MerchantSummary seller, IdentityAccountView buyer) {
        String buyerName = buyer != null ? buyer.displayName() : null;
        String buyerAvatarUrl = buyer != null && buyer.avatar() != null && !buyer.avatar().isBlank()
                ? buyer.avatar().trim()
                : null;
        return OrderViews.of(order, seller, buyerName, buyerAvatarUrl);
    }
}
