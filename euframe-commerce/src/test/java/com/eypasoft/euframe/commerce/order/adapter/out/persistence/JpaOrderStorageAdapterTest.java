package com.eypasoft.euframe.commerce.order.adapter.out.persistence;

import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.domain.PaymentMethod;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderPersistencePort.OrderHeader;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderPersistencePort.PendingOrderCandidate;
import com.eypasoft.euframe.commerce.order.domain.Consignee;
import com.eypasoft.euframe.commerce.order.domain.OrderCharges;
import com.eypasoft.euframe.commerce.order.domain.OrderLine;
import com.eypasoft.euframe.commerce.order.domain.OrderShipment;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Limit;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Unit tests for {@link JpaOrderStorageAdapter#findByBuyer} keyword search pagination and count short-circuiting. */
class JpaOrderStorageAdapterTest {

    private static final long BUYER_ID = 42L;
    private static final long MERCHANT_ID = 7L;
    private static final Instant FIXED_NOW = Instant.parse("2026-09-20T12:00:00Z");

    private ShopOrderRepository orders;
    private OrderLineRepository lines;
    private OrderEventRepository events;
    private OrderShipmentRepository shipments;
    private JpaOrderStorageAdapter adapter;

    @BeforeEach
    void setUp() {
        orders = mock(ShopOrderRepository.class);
        lines = mock(OrderLineRepository.class);
        events = mock(OrderEventRepository.class);
        shipments = mock(OrderShipmentRepository.class);
        adapter = new JpaOrderStorageAdapter(orders, lines, events, shipments, Clock.fixed(FIXED_NOW, ZoneOffset.UTC));
    }

    @Test
    void firstPageWithFewerItemsThanPageSizeSkipsCountQueryAndPreservesOrder() {
        ShopOrderEntity older = orderEntity(101L, "ORD-101", OrderStatus.PAID);
        ShopOrderEntity newer = orderEntity(202L, "ORD-202", OrderStatus.PAID);
        when(orders.searchByBuyerIds(BUYER_ID, "PAID", "%twilight%", 10, 0L))
                .thenReturn(List.of(202L, 101L));
        when(orders.findAllById(List.of(202L, 101L))).thenReturn(List.of(older, newer));
        when(lines.findByOrderIdInOrderByIdAsc(List.of(202L, 101L)))
                .thenReturn(List.of(lineEntity(1L, 101L), lineEntity(2L, 202L)));
        when(shipments.findByOrderIdIn(List.of(202L, 101L))).thenReturn(List.of());

        PageResult<ShopOrder> page = adapter.findByBuyer(BUYER_ID, OrderStatus.PAID, "Twilight", new PageWindow(0, 10));

        assertThat(page.totalElements()).isEqualTo(2L);
        assertThat(page.content()).extracting(ShopOrder::id).containsExactly(202L, 101L);
        verify(orders, never()).countSearchByBuyer(anyLong(), any(), anyString());
    }

    @Test
    void emptyFirstPageSkipsCountQuery() {
        when(orders.searchByBuyerIds(BUYER_ID, null, "%missing%", 10, 0L)).thenReturn(List.of());

        PageResult<ShopOrder> page = adapter.findByBuyer(BUYER_ID, null, "missing", new PageWindow(0, 10));

        assertThat(page.content()).isEmpty();
        assertThat(page.totalElements()).isZero();
        verify(orders, never()).countSearchByBuyer(anyLong(), any(), anyString());
        verify(orders, never()).findAllById(any());
    }

    @Test
    void fullFirstPageRunsCountQuery() {
        ShopOrderEntity first = orderEntity(301L, "ORD-301", OrderStatus.PENDING_PAYMENT);
        ShopOrderEntity second = orderEntity(300L, "ORD-300", OrderStatus.PENDING_PAYMENT);
        when(orders.searchByBuyerIds(BUYER_ID, null, "%stand%", 2, 0L)).thenReturn(List.of(301L, 300L));
        when(orders.countSearchByBuyer(BUYER_ID, null, "%stand%")).thenReturn(5L);
        when(orders.findAllById(List.of(301L, 300L))).thenReturn(List.of(second, first));
        when(lines.findByOrderIdInOrderByIdAsc(List.of(301L, 300L)))
                .thenReturn(List.of(lineEntity(10L, 301L), lineEntity(11L, 300L)));
        when(shipments.findByOrderIdIn(List.of(301L, 300L))).thenReturn(List.of());

        PageResult<ShopOrder> page = adapter.findByBuyer(BUYER_ID, null, "stand", new PageWindow(0, 2));

        assertThat(page.totalElements()).isEqualTo(5L);
        assertThat(page.content()).extracting(ShopOrder::id).containsExactly(301L, 300L);
        verify(orders).countSearchByBuyer(BUYER_ID, null, "%stand%");
    }

    @Test
    void subsequentPageWithPartialResultsRunsCountQuery() {
        ShopOrderEntity last = orderEntity(100L, "ORD-100", OrderStatus.PAID);
        when(orders.searchByBuyerIds(BUYER_ID, "PAID", "%poster%", 2, 2L)).thenReturn(List.of(100L));
        when(orders.countSearchByBuyer(BUYER_ID, "PAID", "%poster%")).thenReturn(3L);
        when(orders.findAllById(List.of(100L))).thenReturn(List.of(last));
        when(lines.findByOrderIdInOrderByIdAsc(List.of(100L))).thenReturn(List.of(lineEntity(20L, 100L)));
        when(shipments.findByOrderIdIn(List.of(100L))).thenReturn(List.of());

        PageResult<ShopOrder> page = adapter.findByBuyer(BUYER_ID, OrderStatus.PAID, "poster", new PageWindow(1, 2));

        assertThat(page.totalElements()).isEqualTo(3L);
        assertThat(page.content()).extracting(ShopOrder::id).containsExactly(100L);
        verify(orders).countSearchByBuyer(BUYER_ID, "PAID", "%poster%");
    }

    @Test
    void emptyOutOfRangePageRunsCountQuery() {
        when(orders.searchByBuyerIds(BUYER_ID, "PAID", "%poster%", 2, 6L)).thenReturn(List.of());
        when(orders.countSearchByBuyer(BUYER_ID, "PAID", "%poster%")).thenReturn(3L);

        PageResult<ShopOrder> page = adapter.findByBuyer(BUYER_ID, OrderStatus.PAID, "poster", new PageWindow(3, 2));

        assertThat(page.content()).isEmpty();
        assertThat(page.totalElements()).isEqualTo(3L);
        verify(orders).countSearchByBuyer(BUYER_ID, "PAID", "%poster%");
        verify(orders, never()).findAllById(any());
    }

    @Test
    void existsByOrderNoDelegatesDirectlyWithoutLoadingAggregate() {
        when(orders.existsByOrderNo("ORD-101")).thenReturn(true);
        when(orders.existsByOrderNo("ORD-999")).thenReturn(false);

        assertThat(adapter.existsByOrderNo("ORD-101")).isTrue();
        assertThat(adapter.existsByOrderNo("ORD-999")).isFalse();

        verify(orders).existsByOrderNo("ORD-101");
        verify(orders).existsByOrderNo("ORD-999");
        verify(orders, never()).findByOrderNo(anyString());
        verify(lines, never()).findByOrderIdOrderByIdAsc(anyLong());
        verify(shipments, never()).findById(anyLong());
    }

    @Test
    void findHeadersByIdsProjectsDirectlyWithoutLoadingLinesOrShipments() {
        ShopOrderRepository.OrderHeaderProjection paid = headerProjection(
                101L, "ORD-101", BUYER_ID, MERCHANT_ID, "CASH", new BigDecimal("79.80"), 0L);
        ShopOrderRepository.OrderHeaderProjection pending = headerProjection(
                102L, "ORD-102", BUYER_ID, MERCHANT_ID, null, new BigDecimal("39.90"), 400L);
        when(orders.findHeadersByIdIn(List.of(101L, 102L))).thenReturn(List.of(paid, pending));

        Map<Long, OrderHeader> result = adapter.findHeadersByIds(List.of(101L, 102L, 101L));

        assertThat(result).containsOnly(
                entry(101L, new OrderHeader(101L, "ORD-101", BUYER_ID, MERCHANT_ID,
                        PaymentMethod.CASH, new BigDecimal("79.80"), 0L)),
                entry(102L, new OrderHeader(102L, "ORD-102", BUYER_ID, MERCHANT_ID,
                        null, new BigDecimal("39.90"), 400L)));
        assertThat(adapter.findHeadersByIds(List.of())).isEmpty();
        assertThat(adapter.findHeadersByIds(null)).isEmpty();
        verify(orders).findHeadersByIdIn(List.of(101L, 102L));
        verify(orders, never()).findAllById(any());
        verifyNoInteractions(lines, shipments);
    }

    @Test
    void findOrderNosByIdsProjectsDirectlyWithoutLoadingLinesOrShipments() {
        ShopOrderRepository.OrderNoProjection first = orderNoProjection(101L, "ORD-101");
        ShopOrderRepository.OrderNoProjection second = orderNoProjection(102L, "ORD-102");
        when(orders.findOrderNosByIdIn(List.of(101L, 102L))).thenReturn(List.of(first, second));

        Map<Long, String> result = adapter.findOrderNosByIds(List.of(101L, 102L, 101L));

        assertThat(result).containsOnly(entry(101L, "ORD-101"), entry(102L, "ORD-102"));
        assertThat(adapter.findOrderNosByIds(List.of())).isEmpty();
        assertThat(adapter.findOrderNosByIds(null)).isEmpty();
        verify(orders).findOrderNosByIdIn(List.of(101L, 102L));
        verify(orders, never()).findAllById(any());
        verifyNoInteractions(lines, shipments);
    }

    @Test
    void findPendingCandidatesBeforeProjectsDirectlyWithoutLoadingLinesOrShipments() {
        Instant cutoff = FIXED_NOW.minusSeconds(1800);
        Instant firstCreated = cutoff.minusSeconds(120);
        Instant secondCreated = cutoff.minusSeconds(60);
        when(orders.findPendingCandidatesBefore(OrderStatus.PENDING_PAYMENT.name(), cutoff, Limit.of(10)))
                .thenReturn(List.of(
                        pendingCandidateProjection(101L, firstCreated),
                        pendingCandidateProjection(102L, secondCreated)));

        List<PendingOrderCandidate> result = adapter.findPendingCandidatesBefore(cutoff, 10);

        assertThat(result).containsExactly(
                new PendingOrderCandidate(101L, firstCreated),
                new PendingOrderCandidate(102L, secondCreated));
        assertThat(adapter.findPendingCandidatesBefore(cutoff, 0)).isEmpty();
        assertThat(adapter.findPendingCandidatesBefore(cutoff, -1)).isEmpty();
        verify(orders).findPendingCandidatesBefore(OrderStatus.PENDING_PAYMENT.name(), cutoff, Limit.of(10));
        verifyNoInteractions(lines, shipments);
    }

    @Test
    void findShippedIdsBeforeProjectsDirectlyWithoutLoadingLinesOrShipments() {
        Instant cutoff = FIXED_NOW.minusSeconds(86400);
        when(orders.findShippedOverdueIdsWithoutOpenAfterSale(cutoff, 10))
                .thenReturn(List.of(201L, 202L));

        List<Long> result = adapter.findShippedIdsBefore(cutoff, 10);

        assertThat(result).containsExactly(201L, 202L);
        assertThat(adapter.findShippedIdsBefore(cutoff, 0)).isEmpty();
        assertThat(adapter.findShippedIdsBefore(cutoff, -5)).isEmpty();
        verify(orders).findShippedOverdueIdsWithoutOpenAfterSale(cutoff, 10);
        verifyNoInteractions(lines, shipments);
    }

    @Test
    void saveAllNewShortCircuitsEmptyAndNullInputs() {
        assertThat(adapter.saveAllNew(null)).isEmpty();
        assertThat(adapter.saveAllNew(List.of())).isEmpty();
        verifyNoInteractions(orders, lines, events, shipments);
    }

    @Test
    void saveAllNewRejectsAlreadyPersistedOrders() {
        ShopOrder persisted = ShopOrder.rehydrate(
                77L, "ORD-077", BUYER_ID, MERCHANT_ID, "key-77",
                List.of(new OrderLine(1L, 10L, 20L, "Stand", "Default", null, new BigDecimal("39.90"), null, 1)),
                OrderStatus.PENDING_PAYMENT, null, null, null, null, FIXED_NOW,
                OrderShipment.of(new Consignee("Alice", "13800000000", "Beijing", "Beijing", "Chaoyang", "Rd 1", null)),
                null, OrderCharges.NONE, true);

        assertThatThrownBy(() -> adapter.saveAllNew(List.of(persisted)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("unsaved");
        verifyNoInteractions(orders, lines, events, shipments);
    }

    @Test
    void saveAllNewBatchesOrdersLinesAndShipmentsInThreeCallsPreservingIdsAndOrdering() {
        Consignee consignee = new Consignee("Alice", "13800000000", "Beijing", "Beijing", "Chaoyang", "Rd 1", "100020");
        ShopOrder first = ShopOrder.create(
                "ORD-501", BUYER_ID, MERCHANT_ID,
                List.of(
                        OrderLine.of(10L, 101L, "Acrylic Stand", "Standard", "https://cdn.example/a.png",
                                new BigDecimal("39.90"), 400L, 2),
                        OrderLine.of(11L, 102L, "Keychain", "Mini", null,
                                new BigDecimal("19.90"), 200L, 1)),
                "idem-batch-1", FIXED_NOW, OrderShipment.of(consignee),
                new OrderCharges(new BigDecimal("8.00"), 80L, new BigDecimal("5.00")), "请加固包装");
        ShopOrder second = ShopOrder.create(
                "ORD-502", BUYER_ID, MERCHANT_ID + 1,
                List.of(OrderLine.of(20L, 201L, "Badge", "Gold", null, null, 500L, 3)),
                "idem-batch-1", FIXED_NOW, OrderShipment.of(consignee), OrderCharges.NONE);

        when(orders.insertBatch(any(), any(), any(), any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(List.of(501L, 502L));
        when(lines.insertBatch(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(List.of(9001L, 9002L, 9003L));
        when(shipments.insertBatch(any(), any(), any(), any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any()))
                .thenReturn(2);

        List<ShopOrder> saved = adapter.saveAllNew(List.of(first, second));

        assertThat(saved).extracting(ShopOrder::id).containsExactly(501L, 502L);
        assertThat(saved.get(0).orderNo()).isEqualTo("ORD-501");
        assertThat(saved.get(0).totalAmount()).isEqualByComparingTo("102.70");
        assertThat(saved.get(0).totalPoints()).isEqualTo(1080L);
        assertThat(saved.get(0).lines()).extracting(OrderLine::id).containsExactly(9001L, 9002L);
        assertThat(saved.get(0).lines()).extracting(OrderLine::productTitle)
                .containsExactly("Acrylic Stand", "Keychain");
        assertThat(saved.get(0).shipment().consignee()).isEqualTo(consignee);
        assertThat(saved.get(0).buyerNote()).isEqualTo("请加固包装");

        assertThat(saved.get(1).orderNo()).isEqualTo("ORD-502");
        assertThat(saved.get(1).totalAmount()).isEqualByComparingTo("0");
        assertThat(saved.get(1).totalPoints()).isEqualTo(1500L);
        assertThat(saved.get(1).lines()).extracting(OrderLine::id).containsExactly(9003L);
        assertThat(saved.get(1).shipment().consignee()).isEqualTo(consignee);
        assertThat(saved.get(1).buyerNote()).isNull();

        ArgumentCaptor<String[]> orderNosCaptor = ArgumentCaptor.forClass(String[].class);
        ArgumentCaptor<String[]> buyerNotesCaptor = ArgumentCaptor.forClass(String[].class);
        ArgumentCaptor<OffsetDateTime[]> createdAtsCaptor = ArgumentCaptor.forClass(OffsetDateTime[].class);
        verify(orders).insertBatch(
                orderNosCaptor.capture(), any(), any(), any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), buyerNotesCaptor.capture(), any(), any(),
                createdAtsCaptor.capture(), org.mockito.ArgumentMatchers.eq(FIXED_NOW));
        assertThat(orderNosCaptor.getValue()).containsExactly("ORD-501", "ORD-502");
        assertThat(buyerNotesCaptor.getValue()).containsExactly("请加固包装", null);
        assertThat(createdAtsCaptor.getValue()).containsExactly(
                FIXED_NOW.atOffset(ZoneOffset.UTC), FIXED_NOW.atOffset(ZoneOffset.UTC));

        ArgumentCaptor<Long[]> lineOrderIdsCaptor = ArgumentCaptor.forClass(Long[].class);
        verify(lines).insertBatch(
                lineOrderIdsCaptor.capture(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
        assertThat(lineOrderIdsCaptor.getValue()).containsExactly(501L, 501L, 502L);

        ArgumentCaptor<Long[]> shipmentOrderIdsCaptor = ArgumentCaptor.forClass(Long[].class);
        verify(shipments).insertBatch(
                shipmentOrderIdsCaptor.capture(), any(), any(), any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), org.mockito.ArgumentMatchers.eq(FIXED_NOW));
        assertThat(shipmentOrderIdsCaptor.getValue()).containsExactly(501L, 502L);

        verify(orders, never()).save(any());
        verify(lines, never()).saveAll(any());
        verify(shipments, never()).save(any());
    }

    private static ShopOrderRepository.PendingOrderCandidateProjection pendingCandidateProjection(long id, Instant createdAt) {
        return new ShopOrderRepository.PendingOrderCandidateProjection() {
            @Override
            public Long getId() {
                return id;
            }

            @Override
            public Instant getCreatedAt() {
                return createdAt;
            }
        };
    }

    private static ShopOrderRepository.OrderHeaderProjection headerProjection(
            long id, String orderNo, long buyerUserId, long merchantId,
            String paymentMethod, BigDecimal totalAmount, long totalPoints) {
        return new ShopOrderRepository.OrderHeaderProjection() {
            @Override
            public Long getId() {
                return id;
            }

            @Override
            public String getOrderNo() {
                return orderNo;
            }

            @Override
            public Long getBuyerUserId() {
                return buyerUserId;
            }

            @Override
            public Long getMerchantId() {
                return merchantId;
            }

            @Override
            public String getPaymentMethod() {
                return paymentMethod;
            }

            @Override
            public BigDecimal getTotalAmount() {
                return totalAmount;
            }

            @Override
            public Long getTotalPoints() {
                return totalPoints;
            }
        };
    }

    private static ShopOrderRepository.OrderNoProjection orderNoProjection(long id, String orderNo) {
        return new ShopOrderRepository.OrderNoProjection() {
            @Override
            public Long getId() {
                return id;
            }

            @Override
            public String getOrderNo() {
                return orderNo;
            }
        };
    }

    private static ShopOrderEntity orderEntity(long id, String orderNo, OrderStatus status) {
        ShopOrderEntity entity = new ShopOrderEntity(orderNo, BUYER_ID, MERCHANT_ID, null, FIXED_NOW);
        ReflectionTestUtils.setField(entity, "id", id);
        entity.setStatus(status.name());
        entity.setTotalAmount(new BigDecimal("39.90"));
        entity.setTotalPoints(0L);
        entity.setCharges(BigDecimal.ZERO, 0L, BigDecimal.ZERO);
        return entity;
    }

    private static OrderLineEntity lineEntity(long id, long orderId) {
        OrderLineEntity entity = new OrderLineEntity(orderId);
        ReflectionTestUtils.setField(entity, "id", id);
        entity.setProductTitle("Twilight Stand");
        entity.setSkuName("Standard");
        entity.setUnitPriceAmount(new BigDecimal("39.90"));
        entity.setQuantity(1);
        entity.setLineTotalAmount(new BigDecimal("39.90"));
        entity.setLineTotalPoints(0L);
        return entity;
    }
}
