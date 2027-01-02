package com.eypasoft.euframe.commerce.order.adapter.out.persistence;

import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.domain.PaymentMethod;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderPersistencePort;
import com.eypasoft.euframe.commerce.order.domain.Consignee;
import com.eypasoft.euframe.commerce.order.domain.OrderActor;
import com.eypasoft.euframe.commerce.order.domain.OrderCharges;
import com.eypasoft.euframe.commerce.order.domain.OrderLine;
import com.eypasoft.euframe.commerce.order.domain.OrderShipment;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.commerce.shared.adapter.out.persistence.JpaPages;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.utils.SqlLikePatterns;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * 订单存储端口的 JPA 实现。
 *
 * <p>读写的粒度都是整个聚合（订单连同全部快照行与发货记录）；行随订单一次写入，
 * 生命周期内不再变——订单的状态迁移只动头与发货记录，不动行。</p>
 *
 * <p>列表查询批量装配行与发货记录（各一次 {@code IN}），逐单查会在订单列表页退化成 N+1。</p>
 */
@Component
class JpaOrderStorageAdapter implements OrderPersistencePort {

    private final ShopOrderRepository orders;
    private final OrderLineRepository lines;
    private final OrderEventRepository events;
    private final OrderShipmentRepository shipments;
    private final Clock clock;

    @Autowired
    JpaOrderStorageAdapter(ShopOrderRepository orders, OrderLineRepository lines,
                           OrderEventRepository events, OrderShipmentRepository shipments) {
        this(orders, lines, events, shipments, Clock.systemUTC());
    }

    JpaOrderStorageAdapter(ShopOrderRepository orders, OrderLineRepository lines,
                           OrderEventRepository events, OrderShipmentRepository shipments, Clock clock) {
        this.orders = orders;
        this.lines = lines;
        this.events = events;
        this.shipments = shipments;
        this.clock = clock;
    }

    @Override
    public ShopOrder save(ShopOrder order) {
        boolean creating = order.id() == ShopOrder.UNSAVED_ID;
        ShopOrderEntity entity = creating
                ? new ShopOrderEntity(order.orderNo(), order.buyerUserId(), order.merchantId(),
                        order.idempotencyKey(), order.createdAt())
                : loadForUpdate(order.id());
        applyMutableState(entity, order);
        entity.setUpdatedAt(clock.instant());
        ShopOrderEntity saved = orders.save(entity);
        // 行在开单时一次写入，之后不再变：新单插入全部行，已有订单不重写行。
        List<OrderLine> persistedLines = creating ? insertLines(saved.getId(), order.lines()) : order.lines();
        saveShipment(saved.getId(), order.shipment(), creating);
        return toDomain(saved, persistedLines, order.shipment());
    }

    @Override
    public List<ShopOrder> saveAllNew(List<ShopOrder> newOrders) {
        if (newOrders == null || newOrders.isEmpty()) return List.of();
        int orderCount = newOrders.size();
        int totalLineCount = 0;
        int shipmentCount = 0;
        for (ShopOrder order : newOrders) {
            Objects.requireNonNull(order, "order");
            if (order.id() != ShopOrder.UNSAVED_ID) {
                throw new IllegalArgumentException("saveAllNew only accepts unsaved orders, got id=" + order.id());
            }
            totalLineCount += order.lines().size();
            if (order.shipment() != null) shipmentCount++;
        }

        Instant now = clock.instant();
        List<Long> orderIds = insertOrderBatch(newOrders, now);
        if (orderIds.size() != orderCount) {
            throw new IllegalStateException("expected " + orderCount + " inserted order ids, got " + orderIds.size());
        }

        List<Long> lineIds = insertLineBatch(newOrders, orderIds, totalLineCount);
        if (lineIds.size() != totalLineCount) {
            throw new IllegalStateException("expected " + totalLineCount + " inserted line ids, got " + lineIds.size());
        }

        if (shipmentCount > 0) {
            insertShipmentBatch(newOrders, orderIds, shipmentCount, now);
        }

        List<ShopOrder> persisted = new ArrayList<>(orderCount);
        int lineCursor = 0;
        for (int i = 0; i < orderCount; i++) {
            ShopOrder source = newOrders.get(i);
            List<OrderLine> sourceLines = source.lines();
            List<OrderLine> persistedLines = new ArrayList<>(sourceLines.size());
            for (OrderLine line : sourceLines) {
                persistedLines.add(new OrderLine(
                        lineIds.get(lineCursor++),
                        line.productId(),
                        line.skuId(),
                        line.productTitle(),
                        line.skuName(),
                        line.imageUrl(),
                        line.unitPriceAmount(),
                        line.unitPricePoints(),
                        line.quantity()));
            }
            persisted.add(ShopOrder.rehydrate(
                    orderIds.get(i),
                    source.orderNo(),
                    source.buyerUserId(),
                    source.merchantId(),
                    source.idempotencyKey(),
                    persistedLines,
                    source.status(),
                    source.paymentMethod(),
                    source.paidAt(),
                    source.cancelledAt(),
                    source.cancelReason(),
                    source.createdAt(),
                    source.shipment(),
                    source.settledAt(),
                    source.charges(),
                    source.automaticSettlement()));
        }
        return persisted;
    }

    @Override
    public Optional<ShopOrder> findById(long orderId) {
        return orders.findById(orderId).map(this::loadAggregate);
    }

    @Override
    public Optional<ShopOrder> findByIdForUpdate(long orderId) {
        return orders.findByIdForUpdate(orderId).map(this::loadAggregate);
    }

    @Override
    public List<ShopOrder> findAllByIdInOrderByIdAscForUpdate(List<Long> orderIds) {
        if (orderIds == null || orderIds.isEmpty()) return List.of();
        return toDomainBatch(orders.findAllByIdInOrderByIdAscForUpdate(orderIds));
    }

    @Override
    public void markAllPaid(Collection<Long> orderIds, PaymentMethod paymentMethod, Instant paidAt) {
        if (orderIds == null || orderIds.isEmpty()) return;
        orders.markAllPaid(orderIds, OrderStatus.PAID.name(), paymentMethod.name(), paidAt, clock.instant());
    }

    @Override
    public PageResult<ShopOrder> findByBuyer(long buyerUserId, OrderStatus status, String keyword, PageWindow window) {
        String pattern = SqlLikePatterns.containsLower(keyword);
        if (pattern == null) {
            PageRequest request = JpaPages.request(window);
            Page<ShopOrderEntity> page = status == null
                    ? orders.findByBuyerUserIdOrderByIdDesc(buyerUserId, request)
                    : orders.findByBuyerUserIdAndStatusOrderByIdDesc(buyerUserId, status.name(), request);
            return JpaPages.toBatchResult(page, window, this::toDomainBatch);
        }
        String statusName = status == null ? null : status.name();
        List<Long> orderedIds =
                orders.searchByBuyerIds(buyerUserId, statusName, pattern, window.size(), window.offset());
        if (orderedIds.isEmpty()) {
            long total = window.number() == 0
                    ? 0L
                    : orders.countSearchByBuyer(buyerUserId, statusName, pattern);
            return PageResult.of(List.of(), window, total);
        }
        long total = window.number() == 0 && orderedIds.size() < window.size()
                ? orderedIds.size()
                : orders.countSearchByBuyer(buyerUserId, statusName, pattern);
        Map<Long, ShopOrderEntity> byId = orders.findAllById(orderedIds).stream()
                .collect(Collectors.toMap(ShopOrderEntity::getId, entity -> entity));
        List<ShopOrderEntity> orderedEntities = orderedIds.stream()
                .map(byId::get)
                .filter(Objects::nonNull)
                .toList();
        return PageResult.of(toDomainBatch(orderedEntities), window, total);
    }

    @Override
    public PageResult<ShopOrder> findByMerchant(long merchantId, OrderStatus status, PageWindow window) {
        PageRequest request = JpaPages.request(window);
        Page<ShopOrderEntity> page = status == null
                ? orders.findByMerchantIdOrderByIdDesc(merchantId, request)
                : orders.findByMerchantIdAndStatusOrderByIdDesc(merchantId, status.name(), request);
        return JpaPages.toBatchResult(page, window, this::toDomainBatch);
    }

    @Override
    public List<ShopOrder> findAllByIds(Collection<Long> orderIds) {
        if (orderIds == null || orderIds.isEmpty()) return List.of();
        return toDomainBatch(orders.findAllById(orderIds));
    }

    @Override
    public Map<Long, OrderHeader> findHeadersByIds(Collection<Long> orderIds) {
        if (orderIds == null || orderIds.isEmpty()) return Map.of();
        List<Long> distinctIds = orderIds.stream().distinct().toList();
        return orders.findHeadersByIdIn(distinctIds).stream()
                .collect(Collectors.toUnmodifiableMap(
                        ShopOrderRepository.OrderHeaderProjection::getId,
                        JpaOrderStorageAdapter::toOrderHeader));
    }

    @Override
    public Map<Long, String> findOrderNosByIds(Collection<Long> orderIds) {
        if (orderIds == null || orderIds.isEmpty()) return Map.of();
        List<Long> distinctIds = orderIds.stream().distinct().toList();
        return orders.findOrderNosByIdIn(distinctIds).stream()
                .collect(Collectors.toUnmodifiableMap(
                        ShopOrderRepository.OrderNoProjection::getId,
                        ShopOrderRepository.OrderNoProjection::getOrderNo));
    }

    @Override
    public PageResult<ShopOrder> findAll(OrderStatus status, PageWindow window) {
        PageRequest request = JpaPages.request(window);
        Page<ShopOrderEntity> page = status == null
                ? orders.findAllByOrderByIdDesc(request)
                : orders.findByStatusOrderByCreatedAtDescIdDesc(status.name(), request);
        return JpaPages.toBatchResult(page, window, this::toDomainBatch);
    }

    @Override
    public Map<OrderStatus, Long> countByMerchantGroupedByStatus(long merchantId) {
        Map<OrderStatus, Long> counts = new EnumMap<>(OrderStatus.class);
        for (Object[] row : orders.countByMerchantGroupedByStatus(merchantId)) {
            counts.put(OrderStatus.valueOf((String) row[0]), (Long) row[1]);
        }
        return counts;
    }

    @Override
    public boolean reserveCheckout(long buyerId, String key, String hash) {
        return orders.reserveCheckout(buyerId, key, hash) == 1 || orders.matchesCheckout(buyerId, key, hash);
    }

    @Override
    public List<ShopOrder> findByBuyerAndIdempotencyKey(long buyerUserId, String idempotencyKey) {
        return toDomainBatch(orders.findByBuyerUserIdAndIdempotencyKeyOrderByIdAsc(buyerUserId, idempotencyKey));
    }

    @Override
    public Optional<ShopOrder> findByOrderNo(String orderNo) {
        return orders.findByOrderNo(orderNo).map(this::loadAggregate);
    }

    @Override
    public boolean existsByOrderNo(String orderNo) {
        return orders.existsByOrderNo(orderNo);
    }

    @Override
    public List<ShopOrder> findPendingBefore(Instant before, int limit) {
        List<ShopOrderEntity> entities = orders.findByStatusAndCreatedAtBeforeOrderByCreatedAtAsc(
                OrderStatus.PENDING_PAYMENT.name(), before, Limit.of(limit));
        return toDomainBatch(entities);
    }

    @Override
    public List<PendingOrderCandidate> findPendingCandidatesBefore(Instant before, int limit) {
        if (limit <= 0) return List.of();
        return orders.findPendingCandidatesBefore(OrderStatus.PENDING_PAYMENT.name(), before, Limit.of(limit)).stream()
                .map(candidate -> new PendingOrderCandidate(candidate.getId(), candidate.getCreatedAt()))
                .toList();
    }

    @Override
    public List<ShopOrder> findShippedBefore(Instant before) {
        return findShippedBefore(before, 500);
    }

    @Override
    public List<ShopOrder> findShippedBefore(Instant before, int limit) {
        if (limit <= 0) return List.of();
        List<ShopOrderEntity> entities = orders.findShippedOverdueWithoutOpenAfterSale(before, limit);
        return toDomainBatch(entities);
    }

    @Override
    public List<Long> findShippedIdsBefore(Instant before, int limit) {
        if (limit <= 0) return List.of();
        return orders.findShippedOverdueIdsWithoutOpenAfterSale(before, limit);
    }

    @Override
    public void appendEvent(long orderId, OrderStatus from, OrderStatus to, OrderActor actor,
                            Long actorId, String note) {
        events.save(new OrderEventEntity(orderId,
                from == null ? null : from.name(), to.name(), actor.name(), actorId, note));
    }

    @Override
    public void appendEvents(List<NewOrderEvent> batch) {
        if (batch == null || batch.isEmpty()) return;
        int size = batch.size();
        Long[] orderIds = new Long[size];
        String[] fromStatuses = new String[size];
        String[] toStatuses = new String[size];
        String[] actorTypes = new String[size];
        Long[] actorIds = new Long[size];
        String[] notes = new String[size];
        for (int i = 0; i < size; i++) {
            NewOrderEvent event = batch.get(i);
            orderIds[i] = event.orderId();
            fromStatuses[i] = event.from() == null ? null : event.from().name();
            toStatuses[i] = event.to().name();
            actorTypes[i] = event.actor().name();
            actorIds[i] = event.actorId();
            notes[i] = event.note();
        }
        events.insertBatch(orderIds, fromStatuses, toStatuses, actorTypes, actorIds, notes);
    }

    @Override
    public List<OrderEventRecord> findEvents(long orderId) {
        return events.findByOrderIdOrderByIdAsc(orderId).stream()
                .map(JpaOrderStorageAdapter::toEventRecord)
                .toList();
    }

    @Override
    public Map<Long, String> findSkuNamesByLineIds(Collection<Long> lineIds) {
        if (lineIds == null || lineIds.isEmpty()) return Map.of();
        return lines.findSkuNamesByIdIn(lineIds).stream()
                .collect(Collectors.toUnmodifiableMap(
                        OrderLineRepository.LineSkuName::getId, OrderLineRepository.LineSkuName::getSkuName));
    }

    /** 单条订单的完整聚合。列表路径走 {@link #toDomainBatch}，别在循环里调它。 */
    private ShopOrder loadAggregate(ShopOrderEntity entity) {
        return toDomain(entity,
                toDomainLines(lines.findByOrderIdOrderByIdAsc(entity.getId())),
                shipments.findById(entity.getId()).map(JpaOrderStorageAdapter::toDomainShipment).orElse(null));
    }

    /** 各一次 IN 查询装配行与发货记录，而不是每单查一次。 */
    private List<ShopOrder> toDomainBatch(List<ShopOrderEntity> entities) {
        if (entities.isEmpty()) return List.of();
        List<Long> ids = entities.stream().map(ShopOrderEntity::getId).toList();
        Map<Long, List<OrderLineEntity>> linesByOrder = lines.findByOrderIdInOrderByIdAsc(ids).stream()
                .collect(Collectors.groupingBy(OrderLineEntity::getOrderId));
        Map<Long, OrderShipmentEntity> shipmentByOrder = shipments.findByOrderIdIn(ids).stream()
                .collect(Collectors.toMap(OrderShipmentEntity::getOrderId, shipment -> shipment));
        return entities.stream()
                .map(entity -> toDomain(entity,
                        toDomainLines(linesByOrder.getOrDefault(entity.getId(), List.of())),
                        toDomainShipment(shipmentByOrder.get(entity.getId()))))
                .toList();
    }

    /**
     * 发货记录的写入。
     *
     * <p>开单时插入收货快照；之后每次 save 只补写承运信息——收货字段在实体上是
     * {@code updatable = false}，快照被改写就不再是快照。</p>
     */
    private void saveShipment(Long orderId, OrderShipment shipment, boolean creating) {
        if (shipment == null) return;
        OrderShipmentEntity entity;
        if (creating) {
            Consignee consignee = shipment.consignee();
            entity = new OrderShipmentEntity(orderId, consignee.name(), consignee.phone(),
                    consignee.province(), consignee.city(), consignee.district(),
                    consignee.detail(), consignee.postalCode(), clock.instant());
        } else {
            entity = shipments.findById(orderId).orElseThrow(() ->
                    new IllegalStateException("order shipment disappeared before save: " + orderId));
        }
        entity.setCarrier(shipment.carrier());
        entity.setTrackingNo(shipment.trackingNo());
        if (shipment.carrier() != null && shipment.trackingNo() != null) entity.recordExpressDelivery();
        entity.setShippedAt(shipment.shippedAt());
        entity.setMerchantNote(shipment.merchantNote());
        entity.setConfirmedAt(shipment.confirmedAt());
        entity.setUpdatedAt(clock.instant());
        shipments.save(entity);
    }

    private List<OrderLine> insertLines(Long orderId, List<OrderLine> orderLines) {
        List<OrderLineEntity> entities = orderLines.stream().map(line -> {
            OrderLineEntity entity = new OrderLineEntity(orderId);
            entity.setProductId(line.productId());
            entity.setSkuId(line.skuId());
            entity.setProductTitle(line.productTitle());
            entity.setSkuName(line.skuName());
            entity.setImageUrl(line.imageUrl());
            entity.setUnitPriceAmount(line.unitPriceAmount());
            entity.setUnitPricePoints(line.unitPricePoints());
            entity.setQuantity(line.quantity());
            entity.setLineTotalAmount(line.lineTotalAmount());
            entity.setLineTotalPoints(line.lineTotalPoints());
            return entity;
        }).toList();
        return toDomainLines(lines.saveAll(entities));
    }

    private List<Long> insertOrderBatch(List<ShopOrder> newOrders, Instant now) {
        int size = newOrders.size();
        String[] orderNos = new String[size];
        Long[] buyerUserIds = new Long[size];
        Long[] merchantIds = new Long[size];
        String[] statuses = new String[size];
        BigDecimal[] totalAmounts = new BigDecimal[size];
        Long[] totalPoints = new Long[size];
        BigDecimal[] shippingAmounts = new BigDecimal[size];
        Long[] shippingPoints = new Long[size];
        BigDecimal[] discountAmounts = new BigDecimal[size];
        String[] idempotencyKeys = new String[size];
        String[] paymentMethods = new String[size];
        OffsetDateTime[] paidAts = new OffsetDateTime[size];
        OffsetDateTime[] cancelledAts = new OffsetDateTime[size];
        String[] cancelReasons = new String[size];
        OffsetDateTime[] settledAts = new OffsetDateTime[size];
        String[] settlementModes = new String[size];
        OffsetDateTime[] createdAts = new OffsetDateTime[size];
        for (int i = 0; i < size; i++) {
            ShopOrder order = newOrders.get(i);
            orderNos[i] = order.orderNo();
            buyerUserIds[i] = order.buyerUserId();
            merchantIds[i] = order.merchantId();
            statuses[i] = order.status().name();
            totalAmounts[i] = order.totalAmount();
            totalPoints[i] = order.totalPoints();
            shippingAmounts[i] = order.shippingAmount();
            shippingPoints[i] = order.shippingPoints();
            discountAmounts[i] = order.discountAmount();
            idempotencyKeys[i] = order.idempotencyKey();
            paymentMethods[i] = order.paymentMethod() == null ? null : order.paymentMethod().name();
            paidAts[i] = toUtcOffset(order.paidAt());
            cancelledAts[i] = toUtcOffset(order.cancelledAt());
            cancelReasons[i] = order.cancelReason();
            settledAts[i] = toUtcOffset(order.settledAt());
            settlementModes[i] = order.automaticSettlement() ? "AUTOMATIC" : "EXTERNAL";
            createdAts[i] = toUtcOffset(order.createdAt());
        }
        return orders.insertBatch(
                orderNos, buyerUserIds, merchantIds, statuses,
                totalAmounts, totalPoints,
                shippingAmounts, shippingPoints, discountAmounts,
                idempotencyKeys, paymentMethods, paidAts,
                cancelledAts, cancelReasons, settledAts,
                settlementModes, createdAts, now);
    }

    private List<Long> insertLineBatch(List<ShopOrder> newOrders, List<Long> orderIds, int totalLineCount) {
        if (totalLineCount == 0) return List.of();
        Long[] lineOrderIds = new Long[totalLineCount];
        Long[] productIds = new Long[totalLineCount];
        Long[] skuIds = new Long[totalLineCount];
        String[] productTitles = new String[totalLineCount];
        String[] skuNames = new String[totalLineCount];
        String[] imageUrls = new String[totalLineCount];
        BigDecimal[] unitPriceAmounts = new BigDecimal[totalLineCount];
        Long[] unitPricePoints = new Long[totalLineCount];
        Integer[] quantities = new Integer[totalLineCount];
        BigDecimal[] lineTotalAmounts = new BigDecimal[totalLineCount];
        Long[] lineTotalPoints = new Long[totalLineCount];
        int idx = 0;
        for (int i = 0; i < newOrders.size(); i++) {
            Long orderId = orderIds.get(i);
            for (OrderLine line : newOrders.get(i).lines()) {
                lineOrderIds[idx] = orderId;
                productIds[idx] = line.productId();
                skuIds[idx] = line.skuId();
                productTitles[idx] = line.productTitle();
                skuNames[idx] = line.skuName();
                imageUrls[idx] = line.imageUrl();
                unitPriceAmounts[idx] = line.unitPriceAmount();
                unitPricePoints[idx] = line.unitPricePoints();
                quantities[idx] = line.quantity();
                lineTotalAmounts[idx] = line.lineTotalAmount();
                lineTotalPoints[idx] = line.lineTotalPoints();
                idx++;
            }
        }
        return lines.insertBatch(
                lineOrderIds, productIds, skuIds, productTitles, skuNames, imageUrls,
                unitPriceAmounts, unitPricePoints, quantities, lineTotalAmounts, lineTotalPoints);
    }

    private void insertShipmentBatch(List<ShopOrder> newOrders, List<Long> orderIds, int shipmentCount, Instant now) {
        Long[] shipmentOrderIds = new Long[shipmentCount];
        String[] receiverNames = new String[shipmentCount];
        String[] receiverPhones = new String[shipmentCount];
        String[] provinces = new String[shipmentCount];
        String[] cities = new String[shipmentCount];
        String[] districts = new String[shipmentCount];
        String[] details = new String[shipmentCount];
        String[] postalCodes = new String[shipmentCount];
        String[] carriers = new String[shipmentCount];
        String[] trackingNos = new String[shipmentCount];
        OffsetDateTime[] shippedAts = new OffsetDateTime[shipmentCount];
        String[] merchantNotes = new String[shipmentCount];
        OffsetDateTime[] confirmedAts = new OffsetDateTime[shipmentCount];
        int idx = 0;
        for (int i = 0; i < newOrders.size(); i++) {
            OrderShipment shipment = newOrders.get(i).shipment();
            if (shipment == null) continue;
            Consignee consignee = shipment.consignee();
            shipmentOrderIds[idx] = orderIds.get(i);
            receiverNames[idx] = consignee.name();
            receiverPhones[idx] = consignee.phone();
            provinces[idx] = consignee.province();
            cities[idx] = consignee.city();
            districts[idx] = consignee.district();
            details[idx] = consignee.detail();
            postalCodes[idx] = consignee.postalCode();
            carriers[idx] = shipment.carrier();
            trackingNos[idx] = shipment.trackingNo();
            shippedAts[idx] = toUtcOffset(shipment.shippedAt());
            merchantNotes[idx] = shipment.merchantNote();
            confirmedAts[idx] = toUtcOffset(shipment.confirmedAt());
            idx++;
        }
        shipments.insertBatch(
                shipmentOrderIds, receiverNames, receiverPhones, provinces, cities, districts, details, postalCodes,
                carriers, trackingNos, shippedAts, merchantNotes, confirmedAts, now);
    }

    private static OffsetDateTime toUtcOffset(Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }

    private ShopOrderEntity loadForUpdate(long orderId) {
        return orders.findById(orderId).orElseThrow(() ->
                new IllegalStateException("order disappeared before save: " + orderId));
    }

    /** 总额在开单时由聚合算定落库，适配器不再重算。 */
    private static void applyMutableState(ShopOrderEntity entity, ShopOrder order) {
        entity.setStatus(order.status().name());
        entity.setPaymentMethod(order.paymentMethod() == null ? null : order.paymentMethod().name());
        entity.setTotalAmount(order.totalAmount());
        entity.setTotalPoints(order.totalPoints());
        entity.setCharges(order.shippingAmount(), order.shippingPoints(), order.discountAmount());
        entity.setPaidAt(order.paidAt());
        entity.setCancelledAt(order.cancelledAt());
        entity.setCancelReason(order.cancelReason());
        entity.setSettledAt(order.settledAt());
    }

    private static ShopOrder toDomain(ShopOrderEntity entity, List<OrderLine> orderLines,
                                      OrderShipment shipment) {
        return ShopOrder.rehydrate(
                entity.getId(),
                entity.getOrderNo(),
                entity.getBuyerUserId(),
                entity.getMerchantId(),
                entity.getIdempotencyKey(),
                orderLines,
                OrderStatus.valueOf(entity.getStatus()),
                entity.getPaymentMethod() == null ? null : PaymentMethod.valueOf(entity.getPaymentMethod()),
                entity.getPaidAt(),
                entity.getCancelledAt(),
                entity.getCancelReason(), entity.getCreatedAt(), shipment, entity.getSettledAt(),
                new OrderCharges(entity.getShippingAmount(), entity.getShippingPoints(), entity.getDiscountAmount()),
                entity.automaticSettlement());
    }

    private static OrderShipment toDomainShipment(OrderShipmentEntity entity) {
        if (entity == null) return null;
        return OrderShipment.rehydrate(
                new Consignee(entity.getReceiverName(), entity.getReceiverPhone(), entity.getProvince(),
                        entity.getCity(), entity.getDistrict(), entity.getDetail(), entity.getPostalCode()),
                entity.getCarrier(),
                entity.getTrackingNo(),
                entity.getShippedAt(),
                entity.getMerchantNote(),
                entity.getConfirmedAt());
    }

    private static List<OrderLine> toDomainLines(List<OrderLineEntity> entities) {
        return entities.stream().map(entity -> new OrderLine(
                entity.getId(),
                entity.getProductId(),
                entity.getSkuId(),
                entity.getProductTitle(),
                entity.getSkuName(),
                entity.getImageUrl(),
                entity.getUnitPriceAmount(),
                entity.getUnitPricePoints(),
                entity.getQuantity())).toList();
    }

    private static OrderHeader toOrderHeader(ShopOrderRepository.OrderHeaderProjection projection) {
        return new OrderHeader(
                projection.getId(),
                projection.getOrderNo(),
                projection.getBuyerUserId(),
                projection.getMerchantId(),
                projection.getPaymentMethod() == null ? null : PaymentMethod.valueOf(projection.getPaymentMethod()),
                projection.getTotalAmount(),
                projection.getTotalPoints());
    }

    private static OrderEventRecord toEventRecord(OrderEventEntity entity) {
        return new OrderEventRecord(
                entity.getFromStatus() == null ? null : OrderStatus.valueOf(entity.getFromStatus()),
                OrderStatus.valueOf(entity.getToStatus()),
                OrderActor.valueOf(entity.getActorType()),
                entity.getActorId(),
                entity.getNote(),
                entity.getCreatedAt());
    }
}
