package com.eypasoft.euframe.commerce.settlement.application;

import com.eypasoft.euframe.commerce.aftersale.application.port.out.AfterSalePersistencePort;
import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.domain.PaymentMethod;
import com.eypasoft.euframe.commerce.order.application.InMemoryOrders;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.commerce.settlement.application.port.out.SettlementPersistencePort;
import com.eypasoft.euframe.commerce.settlement.domain.MerchantSettlement;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import org.springframework.dao.DataIntegrityViolationException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;

/**
 * 结算存储端口的内存替身。复刻 {@code uk_merchant_settlement_order}（一张单至多结算一次）；
 * 「可以结算的单」「还没结算的进账」按订单与售后回答，与真库的查询同一口径。
 */
final class InMemorySettlements implements SettlementPersistencePort {

    private final Map<Long, MerchantSettlement> stored = new LinkedHashMap<>();
    private final AtomicLong sequence = new AtomicLong();
    private final InMemoryOrders orders;
    private final AfterSalePersistencePort afterSales;

    InMemorySettlements(InMemoryOrders orders, AfterSalePersistencePort afterSales) {
        this.orders = orders;
        this.afterSales = afterSales;
    }

    @Override
    public MerchantSettlement save(MerchantSettlement settlement) {
        if (stored.values().stream().anyMatch(other -> other.orderId() == settlement.orderId())) {
            throw new DataIntegrityViolationException("uk_merchant_settlement_order");
        }
        MerchantSettlement saved = settlement.withId(sequence.incrementAndGet());
        stored.put(saved.id(), saved);
        return saved;
    }

    @Override
    public List<Long> findSettleableOrderIds(Instant receivedBefore, int limit) {
        return allOrders().stream()
                .filter(order -> order.status() == OrderStatus.FULFILLED && order.settledAt() == null)
                .filter(order -> order.shipment() != null && order.shipment().confirmedAt() != null
                        && order.shipment().confirmedAt().isBefore(receivedBefore))
                .filter(order -> afterSales.findOpenByOrder(order.id()).isEmpty())
                .sorted(Comparator.comparing((ShopOrder order) -> order.shipment().confirmedAt())
                        .thenComparingLong(ShopOrder::id))
                .limit(limit)
                .map(ShopOrder::id)
                .toList();
    }

    @Override
    public PageResult<MerchantSettlement> findByMerchant(long merchantId, PageWindow window) {
        List<MerchantSettlement> matched = stored.values().stream()
                .filter(settlement -> settlement.merchantId() == merchantId)
                .sorted(Comparator.comparingLong(MerchantSettlement::id).reversed())
                .toList();
        return PageResult.of(matched, window, matched.size());
    }

    @Override
    public SettledTotals settledTotalsOf(long merchantId) {
        List<MerchantSettlement> mine = stored.values().stream()
                .filter(settlement -> settlement.merchantId() == merchantId).toList();
        return new SettledTotals(sum(mine, MerchantSettlement::grossAmount),
                sum(mine, MerchantSettlement::commissionAmount), sum(mine, MerchantSettlement::netAmount),
                mine.stream().map(MerchantSettlement::points).filter(Objects::nonNull).mapToLong(Long::longValue).sum(),
                mine.size());
    }

    @Override
    public PendingTotals pendingTotalsOf(long merchantId) {
        List<ShopOrder> pending = allOrders().stream()
                .filter(order -> order.merchantId() == merchantId && order.settledAt() == null)
                .filter(order -> order.status() == OrderStatus.PAID || order.status() == OrderStatus.SHIPPED
                        || order.status() == OrderStatus.FULFILLED)
                .toList();
        BigDecimal amount = pending.stream().filter(order -> order.paymentMethod() != PaymentMethod.POINTS)
                .map(ShopOrder::totalAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        long points = pending.stream().filter(order -> order.paymentMethod() == PaymentMethod.POINTS)
                .mapToLong(ShopOrder::totalPoints).sum();
        return new PendingTotals(amount, points);
    }

    private List<ShopOrder> allOrders() {
        return orders.findAll(null, new PageWindow(0, 1000)).content();
    }

    private static BigDecimal sum(List<MerchantSettlement> settlements,
                                  Function<MerchantSettlement, BigDecimal> amount) {
        return settlements.stream().map(amount).filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
