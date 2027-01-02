package com.eypasoft.euframe.commerce.order.application;

import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.domain.PaymentMethod;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderPersistencePort;
import com.eypasoft.euframe.commerce.order.domain.OrderActor;
import com.eypasoft.euframe.commerce.order.domain.OrderLine;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import org.springframework.dao.DataIntegrityViolationException;

import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 订单存储端口的内存替身。
 *
 * <p>手写而不是 Mockito，理由与 InMemoryProducts 相同：这个端口的关键行为是
 * 「保存时给新订单与新行分配 id、记录创建时间」，用打桩表达要在每个用例里重复一遍。
 * 真库行为由 {@code OrderPersistenceIntegrationTest} 覆盖。</p>
 *
 * <p>幂等键的唯一约束照真库的 uk_shop_order_idempotency 复刻：(买家, 键, 商户) 重复就抛。
 * 替身比真库宽松，正是跨商户结算撞键这个缺陷一度只在线上暴露的原因（V62）。</p>
 */
public final class InMemoryOrders implements OrderPersistencePort {

    private final Map<String, String> checkoutKeys = new LinkedHashMap<>();

    @Override
    public boolean reserveCheckout(long buyerId, String key, String hash) {
        String receipt = buyerId + ":" + key;
        // In the database an unsuccessful checkout rolls its receipt back with the order.
        if (findByBuyerAndIdempotencyKey(buyerId, key).isEmpty()) checkoutKeys.put(receipt, hash);
        return hash.equals(checkoutKeys.get(receipt)) || !checkoutKeys.containsKey(receipt);
    }

    private final Map<Long, ShopOrder> stored = new LinkedHashMap<>();
    private final Map<Long, List<OrderEventRecord>> eventsByOrder = new LinkedHashMap<>();
    private final Map<Long, Instant> createdAtById = new LinkedHashMap<>();
    private final java.util.Set<Long> lockedOrderIds = new java.util.LinkedHashSet<>();
    private final AtomicLong sequence = new AtomicLong();
    private final AtomicLong lineSequence = new AtomicLong();
    private final Clock clock;

    public InMemoryOrders(Clock clock) {
        this.clock = clock;
    }

    @Override
    public ShopOrder save(ShopOrder order) {
        boolean isNew = order.id() == ShopOrder.UNSAVED_ID;
        if (isNew && order.idempotencyKey() != null && stored.values().stream().anyMatch(existing ->
                existing.buyerUserId() == order.buyerUserId() && existing.merchantId() == order.merchantId()
                        && order.idempotencyKey().equals(existing.idempotencyKey()))) {
            throw new DataIntegrityViolationException("uk_shop_order_idempotency");
        }
        long id = isNew ? sequence.incrementAndGet() : order.id();
        List<OrderLine> lines = order.lines().stream()
                .map(line -> line.id() != OrderLine.UNSAVED_ID ? line
                        : new OrderLine(lineSequence.incrementAndGet(), line.productId(), line.skuId(),
                                line.productTitle(), line.skuName(), line.imageUrl(), line.unitPriceAmount(),
                                line.unitPricePoints(), line.quantity()))
                .toList();
        ShopOrder saved = ShopOrder.rehydrate(id, order.orderNo(), order.buyerUserId(), order.merchantId(),
                order.idempotencyKey(), lines, order.status(), order.paymentMethod(), order.paidAt(),
                order.cancelledAt(), order.cancelReason(), order.createdAt(), order.shipment(), order.settledAt(),
                order.charges(), order.automaticSettlement());
        stored.put(id, saved);
        if (isNew) createdAtById.put(id, order.createdAt());
        return saved;
    }

    @Override
    public Optional<ShopOrder> findById(long orderId) {
        return Optional.ofNullable(stored.get(orderId));
    }

    /** 内存里没有行锁可加：单线程的单元测试里，它与 findById 等价。 */
    @Override
    public Optional<ShopOrder> findByIdForUpdate(long orderId) {
        lockedOrderIds.add(orderId);
        return findById(orderId);
    }

    @Override
    public List<ShopOrder> findAllByIdInOrderByIdAscForUpdate(List<Long> orderIds) {
        if (orderIds == null || orderIds.isEmpty()) return List.of();
        return orderIds.stream()
                .distinct()
                .sorted(Comparator.naturalOrder())
                .peek(lockedOrderIds::add)
                .map(stored::get)
                .filter(java.util.Objects::nonNull)
                .toList();
    }

    @Override
    public void markAllPaid(Collection<Long> orderIds, PaymentMethod paymentMethod, Instant paidAt) {
        if (orderIds == null || orderIds.isEmpty()) return;
        for (Long id : orderIds) {
            ShopOrder existing = stored.get(id);
            if (existing == null) continue;
            stored.put(id, ShopOrder.rehydrate(
                    existing.id(), existing.orderNo(), existing.buyerUserId(), existing.merchantId(),
                    existing.idempotencyKey(), existing.lines(), OrderStatus.PAID, paymentMethod, paidAt,
                    existing.cancelledAt(), existing.cancelReason(), existing.createdAt(),
                    existing.shipment(), existing.settledAt(), existing.charges(),
                    existing.automaticSettlement()));
        }
    }

    /** 测「状态迁移前先锁了订单」的用例用：哪些订单被锁过。 */
    public java.util.Set<Long> lockedOrderIds() {
        return java.util.Collections.unmodifiableSet(lockedOrderIds);
    }

    @Override
    public PageResult<ShopOrder> findByBuyer(long buyerUserId, OrderStatus status, String keyword, PageWindow window) {
        String normalized = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        List<ShopOrder> matched = stored.values().stream()
                .filter(order -> order.buyerUserId() == buyerUserId)
                .filter(order -> status == null || order.status() == status)
                .filter(order -> normalized.isEmpty() || matchesKeyword(order, normalized))
                .sorted(Comparator.comparingLong(ShopOrder::id).reversed())
                .toList();
        return PageResult.of(matched, window, matched.size());
    }

    private static boolean matchesKeyword(ShopOrder order, String lowerKeyword) {
        if (order.orderNo().toLowerCase(Locale.ROOT).contains(lowerKeyword)) return true;
        return order.lines().stream().anyMatch(line ->
                line.productTitle().toLowerCase(Locale.ROOT).contains(lowerKeyword)
                        || line.skuName().toLowerCase(Locale.ROOT).contains(lowerKeyword));
    }

    @Override
    public PageResult<ShopOrder> findByMerchant(long merchantId, OrderStatus status, PageWindow window) {
        List<ShopOrder> matched = stored.values().stream()
                .filter(order -> order.merchantId() == merchantId)
                .filter(order -> status == null || order.status() == status)
                .sorted(Comparator.comparingLong(ShopOrder::id).reversed())
                .toList();
        return PageResult.of(matched, window, matched.size());
    }

    @Override
    public List<ShopOrder> findAllByIds(Collection<Long> orderIds) {
        return orderIds.stream().distinct().map(stored::get).filter(java.util.Objects::nonNull).toList();
    }

    @Override
    public PageResult<ShopOrder> findAll(OrderStatus status, PageWindow window) {
        List<ShopOrder> matched = stored.values().stream()
                .filter(order -> status == null || order.status() == status)
                .sorted(Comparator.comparingLong(ShopOrder::id).reversed())
                .toList();
        return PageResult.of(matched, window, matched.size());
    }

    @Override
    public Map<OrderStatus, Long> countByMerchantGroupedByStatus(long merchantId) {
        // 与真实 GROUP BY 一致：没有订单的状态不出现在结果里，补齐是调用方的事
        return stored.values().stream()
                .filter(order -> order.merchantId() == merchantId)
                .collect(java.util.stream.Collectors.groupingBy(ShopOrder::status,
                        java.util.stream.Collectors.counting()));
    }

    @Override
    public List<ShopOrder> findByBuyerAndIdempotencyKey(long buyerUserId, String idempotencyKey) {
        return stored.values().stream()
                .filter(order -> order.buyerUserId() == buyerUserId
                        && idempotencyKey.equals(order.idempotencyKey()))
                .sorted(Comparator.comparingLong(ShopOrder::id))
                .toList();
    }

    @Override
    public Optional<ShopOrder> findByOrderNo(String orderNo) {
        return stored.values().stream().filter(order -> order.orderNo().equals(orderNo)).findFirst();
    }

    @Override
    public boolean existsByOrderNo(String orderNo) {
        return stored.values().stream().anyMatch(order -> order.orderNo().equals(orderNo));
    }

    @Override
    public List<ShopOrder> findPendingBefore(Instant before, int limit) {
        if (limit <= 0) return List.of();
        return stored.values().stream()
                .filter(order -> order.status() == OrderStatus.PENDING_PAYMENT)
                .filter(order -> createdAtById.getOrDefault(order.id(), Instant.EPOCH).isBefore(before))
                .sorted(Comparator.comparing(order -> createdAtById.getOrDefault(order.id(), Instant.EPOCH)))
                .limit(limit)
                .toList();
    }

    @Override
    public List<PendingOrderCandidate> findPendingCandidatesBefore(Instant before, int limit) {
        if (limit <= 0) return List.of();
        return stored.values().stream()
                .filter(order -> order.status() == OrderStatus.PENDING_PAYMENT)
                .filter(order -> createdAtById.getOrDefault(order.id(), Instant.EPOCH).isBefore(before))
                .sorted(Comparator.comparing(order -> createdAtById.getOrDefault(order.id(), Instant.EPOCH)))
                .limit(limit)
                .map(order -> new PendingOrderCandidate(
                        order.id(), createdAtById.getOrDefault(order.id(), Instant.EPOCH)))
                .toList();
    }

    @Override
    public List<ShopOrder> findShippedBefore(Instant before) {
        return stored.values().stream()
                .filter(order -> order.status() == OrderStatus.SHIPPED)
                .filter(order -> order.shipment() != null && order.shipment().shippedAt() != null
                        && order.shipment().shippedAt().isBefore(before))
                .toList();
    }

    @Override
    public List<Long> findShippedIdsBefore(Instant before, int limit) {
        if (limit <= 0) return List.of();
        return stored.values().stream()
                .filter(order -> order.status() == OrderStatus.SHIPPED)
                .filter(order -> order.shipment() != null
                        && order.shipment().confirmedAt() == null
                        && order.shipment().shippedAt() != null
                        && order.shipment().shippedAt().isBefore(before))
                .sorted(Comparator.comparing((ShopOrder order) -> order.shipment().shippedAt())
                        .thenComparingLong(ShopOrder::id))
                .limit(limit)
                .map(ShopOrder::id)
                .toList();
    }

    @Override
    public void appendEvent(long orderId, OrderStatus from, OrderStatus to, OrderActor actor,
                            Long actorId, String note) {
        eventsByOrder.computeIfAbsent(orderId, key -> new java.util.ArrayList<>())
                .add(new OrderEventRecord(from, to, actor, actorId, note, clock.instant()));
    }

    @Override
    public List<OrderEventRecord> findEvents(long orderId) {
        return List.copyOf(eventsByOrder.getOrDefault(orderId, List.of()));
    }

    @Override
    public Map<Long, String> findSkuNamesByLineIds(java.util.Collection<Long> lineIds) {
        if (lineIds == null || lineIds.isEmpty()) return Map.of();
        Map<Long, String> names = new LinkedHashMap<>();
        for (ShopOrder order : stored.values()) {
            order.lines().stream()
                    .filter(line -> lineIds.contains(line.id()))
                    .forEach(line -> names.put(line.id(), line.skuName()));
        }
        return names;
    }
}
