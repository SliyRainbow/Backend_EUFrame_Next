package com.eypasoft.euframe.commerce.order.application;

import com.eypasoft.euframe.commerce.application.port.in.OrderView;
import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.domain.PaymentMethod;
import com.eypasoft.euframe.commerce.merchant.application.MerchantStorageStub;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderNotificationPort;
import com.eypasoft.euframe.commerce.domain.MerchantStatus;
import com.eypasoft.euframe.commerce.order.domain.OrderLine;
import com.eypasoft.euframe.commerce.order.domain.OrderTestFixtures;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OrderShippingServiceTest {

    private static final long MERCHANT = 11L;
    private static final long SHOPKEEPER = 31L;
    private static final long BUYER = 21L;
    private static final long OUTSIDER = 99L;
    private static final Instant NOW = Instant.parse("2026-09-22T08:00:00Z");

    private InMemoryOrders orders;
    private RecordingOrderNotifications notifications;
    private boolean afterSaleHoldsShipment;
    private OrderShippingService service;

    @BeforeEach
    void setUp() {
        orders = new InMemoryOrders(Clock.fixed(NOW, ZoneOffset.UTC));
        notifications = new RecordingOrderNotifications();
        service = serviceWith(new MerchantStorageStub(MERCHANT, SHOPKEEPER));
    }

    private OrderShippingService serviceWith(MerchantStorageStub merchants) {
        return new OrderShippingService(orders, merchants.directory(), merchants.workspace(),
                orderId -> afterSaleHoldsShipment, notifications.notifier(merchants), Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static OrderLine physicalLine() {
        return OrderLine.of(100L, 1L, "亚克力立牌", "标准款", new BigDecimal("39.90"), null, 1);
    }

    /** 一张已付款、等待发货的实物订单。 */
    private ShopOrder paidPhysicalOrder() {
        ShopOrder order = OrderTestFixtures.pendingOrder("202609220001", BUYER, MERCHANT,
                List.of(physicalLine()), "key-1", NOW);
        order.markPaid(PaymentMethod.CASH, NOW);
        return orders.save(order);
    }

    // ------------------------------------------------------------------
    // 发货
    // ------------------------------------------------------------------

    @Test
    void shippingMovesTheOrderAndLeavesAnAuditEvent() {
        ShopOrder order = paidPhysicalOrder();

        OrderView shipped = service.ship(SHOPKEEPER, order.id(), "顺丰速运", "SF1234567890", "已附赠品");

        assertThat(shipped.status()).isEqualTo(OrderStatus.SHIPPED);
        assertThat(shipped.shipment().carrier()).isEqualTo("顺丰速运");
        assertThat(shipped.shipment().trackingNo()).isEqualTo("SF1234567890");
        assertThat(shipped.shipment().shippedAt()).isEqualTo(NOW);
        // 状态迁移必须留痕：谁、从哪到哪
        assertThat(orders.findEvents(order.id())).last().satisfies(event -> {
            assertThat(event.from()).isEqualTo(OrderStatus.PAID);
            assertThat(event.to()).isEqualTo(OrderStatus.SHIPPED);
            assertThat(event.actorId()).isEqualTo(SHOPKEEPER);
        });
        // 买家收到发货通知，带着承运商与运单号
        assertThat(notifications.published()).singleElement().satisfies(notice -> {
            assertThat(notice.recipientId()).isEqualTo(BUYER);
            assertThat(notice.event()).isEqualTo(OrderNotificationPort.Event.ORDER_SHIPPED);
            assertThat(notice.details()).containsEntry("carrier", "顺丰速运").containsEntry("trackingNo", "SF1234567890");
        });
    }

    @Test
    void anOrderWhoseBuyerAskedForARefundIsNotShippedUntilTheShopAnswers() {
        ShopOrder order = paidPhysicalOrder();
        afterSaleHoldsShipment = true;

        // 发出去的话，钱退了货也到了买家手里：先答复售后（同意就退款，拒绝了再发）
        assertThatThrownBy(() -> service.ship(SHOPKEEPER, order.id(), "顺丰速运", "SF1", null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("请先处理售后");
        assertThat(orders.findById(order.id()).orElseThrow().status()).isEqualTo(OrderStatus.PAID);
        assertThat(notifications.published()).isEmpty();
    }

    @Test
    void anotherShopCannotShipMyOrder() {
        ShopOrder order = paidPhysicalOrder();
        // 别家店的店主：是商户，但不是这张单的商户
        OrderShippingService otherShop = serviceWith(new MerchantStorageStub(12L, OUTSIDER));

        // 404 而不是 403：403 等于确认「这张单存在，只是不归你」
        assertThatThrownBy(() -> otherShop.ship(OUTSIDER, order.id(), "顺丰速运", "SF1", null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("订单不存在");
        assertThat(orders.findById(order.id()).orElseThrow().status()).isEqualTo(OrderStatus.PAID);
    }

    @Test
    void someoneWhoIsNotAMerchantCannotShipAnything() {
        ShopOrder order = paidPhysicalOrder();

        assertThatThrownBy(() -> service.ship(OUTSIDER, order.id(), "顺丰速运", "SF1", null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("还没有开店");
    }

    @Test
    void aSuspendedShopStillShipsWhatWasAlreadyPaidFor() {
        ShopOrder order = paidPhysicalOrder();
        OrderShippingService suspended = serviceWith(
                new MerchantStorageStub(MERCHANT, SHOPKEEPER, MerchantStatus.SUSPENDED));

        // 被平台暂停的店不再接新单，但买家的钱已经付了：这张单仍要发出去
        assertThat(suspended.ship(SHOPKEEPER, order.id(), "顺丰速运", "SF1", null).status())
                .isEqualTo(OrderStatus.SHIPPED);
    }

    @Test
    void aClosedShopCannotShip() {
        ShopOrder order = paidPhysicalOrder();
        OrderShippingService closed = serviceWith(
                new MerchantStorageStub(MERCHANT, SHOPKEEPER, MerchantStatus.CLOSED));

        assertThatThrownBy(() -> closed.ship(SHOPKEEPER, order.id(), "顺丰速运", "SF1", null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("已关闭");
        assertThat(orders.findById(order.id()).orElseThrow().status()).isEqualTo(OrderStatus.PAID);
    }

    @Test
    void anUnpaidOrderCannotBeShipped() {
        ShopOrder unpaid = orders.save(OrderTestFixtures.pendingOrder("202609220002", BUYER, MERCHANT,
                List.of(physicalLine()), "key-2", NOW));

        assertThatThrownBy(() -> service.ship(SHOPKEEPER, unpaid.id(), "顺丰速运", "SF1", null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不能发货");
    }

    // ------------------------------------------------------------------
    // 确认收货
    // ------------------------------------------------------------------

    @Test
    void theBuyerConfirmsReceiptAndTheOrderIsComplete() {
        ShopOrder order = paidPhysicalOrder();
        service.ship(SHOPKEEPER, order.id(), "顺丰速运", "SF1", null);

        OrderView done = service.confirmReceiptByBuyer(BUYER, order.id());

        assertThat(done.status()).isEqualTo(OrderStatus.FULFILLED);
        assertThat(done.shipment().confirmedAt()).isEqualTo(NOW);
        assertThat(orders.findEvents(order.id())).last().satisfies(event -> {
            assertThat(event.from()).isEqualTo(OrderStatus.SHIPPED);
            assertThat(event.to()).isEqualTo(OrderStatus.FULFILLED);
            assertThat(event.actorId()).isEqualTo(BUYER);
        });
        // 店主知道这张单完成了；买家自己确认的，不再通知买家
        assertThat(notifications.eventsFor(SHOPKEEPER))
                .containsExactly(OrderNotificationPort.Event.MERCHANT_ORDER_COMPLETED);
        assertThat(notifications.eventsFor(BUYER)).containsExactly(OrderNotificationPort.Event.ORDER_SHIPPED);
    }

    @Test
    void someoneElseCannotConfirmMyReceipt() {
        ShopOrder order = paidPhysicalOrder();
        service.ship(SHOPKEEPER, order.id(), "顺丰速运", "SF1", null);

        assertThatThrownBy(() -> service.confirmReceiptByBuyer(OUTSIDER, order.id()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("订单不存在");
    }

    @Test
    void confirmingBeforeShippingIsRejected() {
        ShopOrder order = paidPhysicalOrder();

        assertThatThrownBy(() -> service.confirmReceiptByBuyer(BUYER, order.id()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不能确认收货");
    }

    // ------------------------------------------------------------------
    // 超时自动确认
    // ------------------------------------------------------------------

    @Test
    void theSystemConfirmsOnBehalfOfABuyerWhoNeverCameBack() {
        ShopOrder order = paidPhysicalOrder();
        service.ship(SHOPKEEPER, order.id(), "顺丰速运", "SF1", null);

        service.confirmReceiptBySystem(order.id());

        ShopOrder reloaded = orders.findById(order.id()).orElseThrow();
        assertThat(reloaded.status()).isEqualTo(OrderStatus.FULFILLED);
        assertThat(orders.findEvents(order.id())).last()
                .satisfies(event -> assertThat(event.actorId()).isNull());
        // 系统代为确认：买家与店主都该知道
        assertThat(notifications.eventsFor(BUYER)).containsExactly(
                OrderNotificationPort.Event.ORDER_SHIPPED, OrderNotificationPort.Event.ORDER_AUTO_CONFIRMED);
        assertThat(notifications.eventsFor(SHOPKEEPER))
                .containsExactly(OrderNotificationPort.Event.MERCHANT_ORDER_COMPLETED);
    }

    @Test
    void systemConfirmationSkipsOrdersTheBuyerAlreadyHandled() {
        // 买家可能刚好在本轮扫描与处理之间自己确认了：跳过而不是抛异常
        ShopOrder order = paidPhysicalOrder();
        service.ship(SHOPKEEPER, order.id(), "顺丰速运", "SF1", null);
        service.confirmReceiptByBuyer(BUYER, order.id());
        int eventsBefore = orders.findEvents(order.id()).size();

        service.confirmReceiptBySystem(order.id());

        assertThat(orders.findEvents(order.id())).hasSize(eventsBefore);
    }

    @Test
    void systemConfirmationSkipsOrdersWithOpenAfterSaleAndBuyerConfirmationLocksOrder() {
        ShopOrder order = paidPhysicalOrder();
        service.ship(SHOPKEEPER, order.id(), "顺丰速运", "SF1", null);
        afterSaleHoldsShipment = true;

        service.confirmReceiptBySystem(order.id());
        assertThat(orders.findById(order.id()).orElseThrow().status()).isEqualTo(OrderStatus.SHIPPED);

        assertThatThrownBy(() -> service.confirmReceiptByBuyer(BUYER, order.id()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("售后");

        afterSaleHoldsShipment = false;
        service.confirmReceiptByBuyer(BUYER, order.id());
        assertThat(orders.lockedOrderIds()).contains(order.id());
        assertThat(orders.findById(order.id()).orElseThrow().status()).isEqualTo(OrderStatus.FULFILLED);
    }

    @Test
    void theSweepOnlyPicksUpOrdersShippedBeforeTheCutoff() {
        ShopOrder order = paidPhysicalOrder();
        service.ship(SHOPKEEPER, order.id(), "顺丰速运", "SF1", null);

        assertThat(orders.findShippedBefore(NOW.minusSeconds(1))).isEmpty();
        assertThat(orders.findShippedBefore(NOW.plusSeconds(1))).extracting(ShopOrder::id)
                .containsExactly(order.id());
    }
}
