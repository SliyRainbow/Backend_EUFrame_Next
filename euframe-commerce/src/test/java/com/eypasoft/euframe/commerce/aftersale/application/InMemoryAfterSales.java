package com.eypasoft.euframe.commerce.aftersale.application;

import com.eypasoft.euframe.commerce.aftersale.application.port.out.AfterSalePersistencePort;
import com.eypasoft.euframe.commerce.aftersale.domain.AfterSale;
import com.eypasoft.euframe.commerce.domain.AfterSaleStatus;
import com.eypasoft.euframe.commerce.domain.RefundProgress;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderPersistencePort;
import com.eypasoft.euframe.commerce.order.domain.OrderActor;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import org.springframework.dao.DataIntegrityViolationException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;

/**
 * 售后单存储端口的内存替身。存进去的是一份重建的拷贝：改了取出来的对象而不 save，库里不变——与真库同义。
 *
 * <p>复刻真库的 {@code uk_after_sale_order_open}（一张单同时至多一个进行中的售后）：替身比真库宽松，缺陷就会躲过单测。
 * 买家与店铺的列表按订单回答，所以要拿着订单存储。</p>
 */
public final class InMemoryAfterSales implements AfterSalePersistencePort {

    private final Map<Long, AfterSale> stored = new LinkedHashMap<>();
    private final Map<Long, List<AfterSaleEventRecord>> events = new LinkedHashMap<>();
    private final AtomicLong sequence = new AtomicLong();
    private final OrderPersistencePort orders;

    public InMemoryAfterSales(OrderPersistencePort orders) {
        this.orders = orders;
    }

    @Override
    public AfterSale save(AfterSale afterSale) {
        long id = afterSale.id() == AfterSale.UNSAVED_ID ? sequence.incrementAndGet() : afterSale.id();
        if (afterSale.isOpen() && stored.values().stream().anyMatch(other -> other.id() != id
                && other.orderId() == afterSale.orderId() && other.isOpen())) {
            throw new DataIntegrityViolationException("uk_after_sale_order_open");
        }
        AfterSale copy = AfterSale.rehydrate(id, afterSale.orderId(), afterSale.type(), afterSale.status(),
                afterSale.reason(), afterSale.resolutionNote(), afterSale.dueAt(), afterSale.returnDestination(),
                afterSale.returnCarrier(), afterSale.returnTrackingNo(), afterSale.returnShippedAt(),
                afterSale.createdAt(), afterSale.closedAt());
        stored.put(id, copy);
        return copy(copy);
    }

    @Override
    public Optional<AfterSale> findById(long afterSaleId) {
        return Optional.ofNullable(stored.get(afterSaleId)).map(InMemoryAfterSales::copy);
    }

    @Override
    public Optional<AfterSale> findByIdForUpdate(long afterSaleId) {
        return findById(afterSaleId);
    }

    @Override
    public List<AfterSale> findByOrder(long orderId) {
        return newestFirst(sale -> sale.orderId() == orderId);
    }

    @Override
    public Optional<AfterSale> findOpenByOrder(long orderId) {
        return findByOrder(orderId).stream().filter(AfterSale::isOpen).findFirst();
    }

    @Override
    public PageResult<AfterSale> findByBuyer(long buyerUserId, PageWindow window) {
        return page(newestFirst(sale -> orderOf(sale).buyerUserId() == buyerUserId), window);
    }

    @Override
    public PageResult<AfterSale> findByMerchant(long merchantId, AfterSaleStatus status, PageWindow window) {
        return page(newestFirst(sale -> orderOf(sale).merchantId() == merchantId
                && (status == null || sale.status() == status)), window);
    }

    @Override
    public PageResult<AfterSale> findByStatus(AfterSaleStatus status, PageWindow window) {
        return page(newestFirst(sale -> status == null || sale.status() == status), window);
    }

    @Override
    public long countByStatus(AfterSaleStatus status) {
        return stored.values().stream()
                .filter(sale -> status == null || sale.status() == status)
                .count();
    }

    @Override
    public List<AfterSale> findOverdue(Instant now, int limit) {
        return stored.values().stream()
                .filter(sale -> sale.dueAt() != null && !sale.dueAt().isAfter(now))
                .sorted(Comparator.comparing(AfterSale::dueAt).thenComparingLong(AfterSale::id))
                .limit(limit)
                .map(InMemoryAfterSales::copy)
                .toList();
    }

    @Override
    public void appendEvent(long afterSaleId, AfterSaleStatus from, AfterSaleStatus to, OrderActor actor, Long actorId,
                            String note, List<Long> evidenceAssetIds) {
        events.computeIfAbsent(afterSaleId, id -> new ArrayList<>())
                .add(new AfterSaleEventRecord(from, to, actor, actorId, note, null, Instant.EPOCH, evidenceAssetIds));
    }

    @Override
    public void appendRefundProgress(long afterSaleId, RefundProgress progress, OrderActor actor, Long actorId,
                                     String note) {
        events.computeIfAbsent(afterSaleId, id -> new ArrayList<>()).add(new AfterSaleEventRecord(
                AfterSaleStatus.REFUNDING, AfterSaleStatus.REFUNDING, actor, actorId, note, progress, Instant.EPOCH));
    }

    @Override
    public List<AfterSaleEventRecord> findEvents(long afterSaleId) {
        return List.copyOf(events.getOrDefault(afterSaleId, List.of()));
    }

    private ShopOrder orderOf(AfterSale sale) {
        return orders.findById(sale.orderId()).orElseThrow();
    }

    private List<AfterSale> newestFirst(Predicate<AfterSale> filter) {
        return stored.values().stream().filter(filter)
                .sorted(Comparator.comparingLong(AfterSale::id).reversed())
                .map(InMemoryAfterSales::copy)
                .toList();
    }

    private static PageResult<AfterSale> page(List<AfterSale> all, PageWindow window) {
        int from = Math.min(all.size(), window.number() * window.size());
        return PageResult.of(all.subList(from, Math.min(all.size(), from + window.size())), window, all.size());
    }

    private static AfterSale copy(AfterSale sale) {
        return AfterSale.rehydrate(sale.id(), sale.orderId(), sale.type(), sale.status(), sale.reason(),
                sale.resolutionNote(), sale.dueAt(), sale.returnDestination(), sale.returnCarrier(),
                sale.returnTrackingNo(), sale.returnShippedAt(), sale.createdAt(), sale.closedAt());
    }
}
