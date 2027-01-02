package com.eypasoft.euframe.commerce.order.application.port.out;

import com.eypasoft.euframe.commerce.order.domain.OrderActor;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.domain.PaymentMethod;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * 订单的持久化出站端口。
 *
 * <p>读写的粒度都是整个聚合（订单连同它的全部行）：订单与行在同一事务成立，
 * 拆成两个端口会出现「订单已建、行还没写进去」的中间态。
 * 事件（order_event）是只追加的审计轨迹，与状态迁移在同一事务写入。</p>
 */
public interface OrderPersistencePort {

    /** 新建或更新整个聚合，含快照行与发货记录。返回带已落库 id 的订单。 */
    ShopOrder save(ShopOrder order);

    /**
     * 批量新建多张订单（含快照行与发货记录），按输入顺序返回带已落库 id 的订单。
     * 默认逐单委托给 {@link #save(ShopOrder)}，供内存替身等测试双实现复用。
     */
    default List<ShopOrder> saveAllNew(List<ShopOrder> newOrders) {
        if (newOrders == null || newOrders.isEmpty()) return List.of();
        return newOrders.stream().map(this::save).toList();
    }

    /** 按 id 取，含全部快照行。 */
    Optional<ShopOrder> findById(long orderId);

    /** 按 id 批量取（列表页一次取齐，不逐条查）。查不到的 id 不出现在结果里。 */
    List<ShopOrder> findAllByIds(Collection<Long> orderIds);

    /** 按 id 批量取订单头部投影（不含订单行与发货记录）。查不到的 id 不出现在结果里。 */
    default Map<Long, OrderHeader> findHeadersByIds(Collection<Long> orderIds) {
        if (orderIds == null || orderIds.isEmpty()) return Map.of();
        return findAllByIds(orderIds.stream().distinct().toList()).stream()
                .collect(Collectors.toUnmodifiableMap(ShopOrder::id, OrderHeader::from));
    }

    /** 按 id 批量取订单号（不含订单行与发货记录）。查不到的 id 不出现在结果里。 */
    default Map<Long, String> findOrderNosByIds(Collection<Long> orderIds) {
        if (orderIds == null || orderIds.isEmpty()) return Map.of();
        return findAllByIds(orderIds.stream().distinct().toList()).stream()
                .collect(Collectors.toUnmodifiableMap(ShopOrder::id, ShopOrder::orderNo));
    }

    /**
     * 按 id 取并锁住订单行，直到当前事务结束。必须在事务里调用。
     *
     * <p>订单支付状态的每次迁移——发起现金支付、通道结算、积分/余额付款、取消——都先经过它：
     * 同一张单上的这些动作于是排队执行，后到的那个看到的已经是前一个的结果，
     * 而不是各自读到「还是待支付」再都往下走。锁顺序固定为「先订单、后支付尝试与钱包」，避免死锁。</p>
     */
    Optional<ShopOrder> findByIdForUpdate(long orderId);

    /**
     * Batch-locks and loads all requested orders in ascending {@code id} order ({@code ORDER BY id ASC FOR UPDATE})
     * to guarantee deadlock-safe multi-order locking in a single query.
     */
    default List<ShopOrder> findAllByIdInOrderByIdAscForUpdate(List<Long> orderIds) {
        if (orderIds == null || orderIds.isEmpty()) return List.of();
        return orderIds.stream()
                .distinct()
                .sorted()
                .map(this::findByIdForUpdate)
                .flatMap(Optional::stream)
                .toList();
    }

    /** Bulk-transitions locked pending orders to PAID in a single database update. */
    default void markAllPaid(Collection<Long> orderIds, PaymentMethod paymentMethod, Instant paidAt) {
        if (orderIds == null || orderIds.isEmpty()) return;
        for (ShopOrder order : findAllByIds(orderIds)) {
            if (order.isPendingPayment()) {
                order.markPaid(paymentMethod, paidAt);
                save(order);
            }
        }
    }

    /** 买家订单列表，新单在前。 */
    default PageResult<ShopOrder> findByBuyer(long buyerUserId, OrderStatus status, PageWindow window) {
        return findByBuyer(buyerUserId, status, null, window);
    }

    /** 买家订单列表，新单在前；{@code keyword} 非空时按订单号、商品标题、规格名与店铺名模糊匹配。 */
    PageResult<ShopOrder> findByBuyer(long buyerUserId, OrderStatus status, String keyword, PageWindow window);

    /**
     * 商户订单列表，新单在前。{@code status} 为 null 表示不筛选。
     *
     * <p>走 {@code idx_shop_order_merchant (merchant_id, status, id)}——
     * 商户后台最常用的就是「我的待发货」这种带状态的查询。</p>
     */
    PageResult<ShopOrder> findByMerchant(long merchantId, OrderStatus status, PageWindow window);

    /** 后台的全站订单，新的在前；status 为 null 时不过滤。 */
    PageResult<ShopOrder> findAll(OrderStatus status, PageWindow window);

    /** 某商户在各状态下的订单数，用于商户工作台的待办角标。一次查询取齐，不逐状态计数。 */
    Map<OrderStatus, Long> countByMerchantGroupedByStatus(long merchantId);

    /**
     * 幂等回放：一次结算建出的全部订单，按 id 升序（即建单顺序）；没有则为空。
     *
     * <p>一次结算按商户拆单，这几张单共用同一个幂等键——键标识的是"那一次结算"，
     * 所以回放要取回一整批（uk_shop_order_idempotency 是 (买家, 键, 商户) 唯一）。</p>
     */
    boolean reserveCheckout(long buyerId, String key, String hash);

    List<ShopOrder> findByBuyerAndIdempotencyKey(long buyerUserId, String idempotencyKey);

    /** 单号查重：orderNo 生成撞 uk_shop_order_no 时重试。 */
    Optional<ShopOrder> findByOrderNo(String orderNo);

    /** 轻量单号存在性检查（不加载订单行与发货记录），供结算生成单号防碰撞使用。 */
    default boolean existsByOrderNo(String orderNo) {
        return findByOrderNo(orderNo).isPresent();
    }

    /** 超时取消扫描：待支付且创建时间早于 {@code before} 的订单，最老的在前，至多 {@code limit} 张。 */
    List<ShopOrder> findPendingBefore(Instant before, int limit);

    /** 超时取消轻量扫描：只取待支付且创建时间早于 {@code before} 的订单 id 与创建时间，最老的在前，至多 {@code limit} 张。 */
    default List<PendingOrderCandidate> findPendingCandidatesBefore(Instant before, int limit) {
        if (limit <= 0) return List.of();
        return findPendingBefore(before, limit).stream()
                .map(order -> new PendingOrderCandidate(order.id(), order.createdAt()))
                .toList();
    }

    /** 自动确认收货扫描：已发货且发货时间早于 {@code before} 的订单。 */
    List<ShopOrder> findShippedBefore(Instant before);

    /** 自动确认收货有界扫描：已发货、无进行中售后且发货时间早于 {@code before} 的订单，至多 {@code limit} 张。 */
    default List<ShopOrder> findShippedBefore(Instant before, int limit) {
        return findShippedBefore(before).stream().limit(Math.max(0, limit)).toList();
    }

    /** 自动确认收货轻量扫描：只取已发货、无进行中售后且发货时间早于 {@code before} 的订单 id，至多 {@code limit} 张。 */
    default List<Long> findShippedIdsBefore(Instant before, int limit) {
        if (limit <= 0) return List.of();
        return findShippedBefore(before, limit).stream()
                .map(ShopOrder::id)
                .toList();
    }

    /** 追加一条状态迁移事件。fromStatus 为 null 表示开单事件。 */
    void appendEvent(long orderId, OrderStatus from, OrderStatus to, OrderActor actor,
                     Long actorId, String note);

    /** Batch-appends order transition events in a single database write. */
    default void appendEvents(List<NewOrderEvent> events) {
        if (events == null || events.isEmpty()) return;
        for (NewOrderEvent event : events) {
            appendEvent(event.orderId(), event.from(), event.to(), event.actor(), event.actorId(), event.note());
        }
    }

    /** 一张订单的全部事件，按发生顺序。 */
    List<OrderEventRecord> findEvents(long orderId);

    /**
     * 按订单行 id 批量取所购规格名（成交快照）。
     *
     * <p>评价列表要显示「购买规格」，而规格名本来就在订单行上、且订单行是不可变快照——
     * 评价表因此不再复制一份，读时来这里批量取。查不到的 id 不出现在结果里。</p>
     */
    Map<Long, String> findSkuNamesByLineIds(Collection<Long> lineIds);

    /** 订单头部的只读投影（不含订单行与发货记录），供售后、退款与结算等视图批量读取。 */
    record OrderHeader(long id, String orderNo, long buyerUserId, long merchantId,
                       PaymentMethod paymentMethod, BigDecimal totalAmount, long totalPoints) {

        public static OrderHeader from(ShopOrder order) {
            return new OrderHeader(
                    order.id(),
                    order.orderNo(),
                    order.buyerUserId(),
                    order.merchantId(),
                    order.paymentMethod(),
                    order.totalAmount(),
                    order.totalPoints());
        }
    }

    /** 超时取消扫描的轻量候选投影（只含 id 与创建时间，不加载订单行与发货记录）。 */
    record PendingOrderCandidate(long id, Instant createdAt) { }

    /** Pending order event payload for batch appends. */
    record NewOrderEvent(long orderId, OrderStatus from, OrderStatus to, OrderActor actor,
                         Long actorId, String note) { }

    /** 事件行（审计轨迹的只读形态，不属于聚合）。 */
    record OrderEventRecord(OrderStatus from, OrderStatus to, OrderActor actor,
                            Long actorId, String note, Instant createdAt) { }
}
