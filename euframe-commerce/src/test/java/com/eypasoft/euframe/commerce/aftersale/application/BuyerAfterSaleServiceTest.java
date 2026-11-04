package com.eypasoft.euframe.commerce.aftersale.application;

import com.eypasoft.euframe.commerce.application.port.in.AfterSaleDetail;
import com.eypasoft.euframe.commerce.application.port.in.AfterSaleView;
import com.eypasoft.euframe.commerce.domain.AfterSaleStatus;
import com.eypasoft.euframe.commerce.domain.PaymentMethod;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderNotificationPort.Event;
import com.eypasoft.euframe.commerce.order.domain.OrderActor;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageWindow;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static com.eypasoft.euframe.commerce.aftersale.application.AfterSaleTestBed.BUYER;
import static com.eypasoft.euframe.commerce.aftersale.application.AfterSaleTestBed.OTHER_BUYER;
import static com.eypasoft.euframe.commerce.aftersale.application.AfterSaleTestBed.SHOPKEEPER;
import static com.eypasoft.euframe.commerce.domain.AfterSaleType.REFUND_ONLY;
import static com.eypasoft.euframe.commerce.domain.AfterSaleType.RETURN_AND_REFUND;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BuyerAfterSaleServiceTest {

    private final AfterSaleTestBed bed = new AfterSaleTestBed();

    @Test
    void aRequestWaitsForTheShopAndTellsTheShopkeeper() {
        ShopOrder order = bed.paidOrder(PaymentMethod.BALANCE);

        AfterSaleView view = bed.buyer.request(BUYER, order.id(), REFUND_ONLY, "拍错了");

        assertThat(view.status()).isEqualTo(AfterSaleStatus.REQUESTED);
        assertThat(view.orderNo()).isEqualTo(order.orderNo());
        assertThat(view.paymentMethod()).isEqualTo(PaymentMethod.BALANCE);
        // 整单原路退：余额付的退钱
        assertThat(view.refundAmount()).isEqualByComparingTo(new BigDecimal("79.80"));
        assertThat(view.refundPoints()).isZero();
        assertThat(bed.afterSales.findEvents(view.id())).singleElement().satisfies(event -> {
            assertThat(event.from()).isNull();
            assertThat(event.actor()).isEqualTo(OrderActor.BUYER);
        });
        assertThat(bed.notifications.eventsFor(SHOPKEEPER)).containsExactly(Event.MERCHANT_AFTER_SALE_REQUESTED);
        // 买家自己做的事不通知买家自己
        assertThat(bed.notifications.eventsFor(BUYER)).isEmpty();
        // 申请要先锁订单：与发货排队
        assertThat(bed.orders.lockedOrderIds()).contains(order.id());
    }

    @Test
    void aPointsOrderIsRefundedInPoints() {
        ShopOrder order = bed.paidOrder(PaymentMethod.POINTS);

        AfterSaleView view = bed.buyer.request(BUYER, order.id(), REFUND_ONLY, "拍错了");

        assertThat(view.refundAmount()).isNull();
        assertThat(view.refundPoints()).isEqualTo(800L);
    }

    @Test
    void someoneElsesOrderIsNotFound() {
        ShopOrder order = bed.paidOrder(PaymentMethod.BALANCE);

        assertThatThrownBy(() -> bed.buyer.request(OTHER_BUYER, order.id(), REFUND_ONLY, "拍错了"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("订单不存在");
        assertThat(bed.afterSales.findByOrder(order.id())).isEmpty();
    }

    @Test
    void oneOrderHasAtMostOneOpenRequest() {
        ShopOrder order = bed.paidOrder(PaymentMethod.BALANCE);
        bed.buyer.request(BUYER, order.id(), REFUND_ONLY, "拍错了");

        assertThatThrownBy(() -> bed.buyer.request(BUYER, order.id(), REFUND_ONLY, "再申请一次"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("进行中的售后");
    }

    @Test
    void askingAndWithdrawingOverAndOverStopsAtTheLimit() {
        ShopOrder order = bed.paidOrder(PaymentMethod.BALANCE);
        for (int i = 0; i < BuyerAfterSaleService.MAX_REQUESTS_PER_ORDER; i++) {
            AfterSaleView view = bed.buyer.request(BUYER, order.id(), REFUND_ONLY, "第 " + i + " 次");
            bed.buyer.withdraw(BUYER, view.id());
        }

        assertThatThrownBy(() -> bed.buyer.request(BUYER, order.id(), REFUND_ONLY, "又来了"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("次数已达上限");
    }

    @Test
    void aWithdrawnRequestIsClosedAndTheOrderUntouched() {
        ShopOrder order = bed.paidOrder(PaymentMethod.BALANCE);
        AfterSaleView view = bed.buyer.request(BUYER, order.id(), REFUND_ONLY, "拍错了");

        AfterSaleView withdrawn = bed.buyer.withdraw(BUYER, view.id());

        assertThat(withdrawn.status()).isEqualTo(AfterSaleStatus.WITHDRAWN);
        assertThat(withdrawn.closedAt()).isNotNull();
        assertThat(bed.order(order.id()).status()).isEqualTo(order.status());
    }

    @Test
    void someoneElseCannotTouchMyRequest() {
        ShopOrder order = bed.paidOrder(PaymentMethod.BALANCE);
        AfterSaleView view = bed.buyer.request(BUYER, order.id(), REFUND_ONLY, "拍错了");

        assertThatThrownBy(() -> bed.buyer.withdraw(OTHER_BUYER, view.id()))
                .isInstanceOf(BusinessException.class).hasMessageContaining("售后单不存在");
        assertThatThrownBy(() -> bed.buyer.get(OTHER_BUYER, view.id()))
                .isInstanceOf(BusinessException.class).hasMessageContaining("售后单不存在");
        assertThatThrownBy(() -> bed.buyer.ofOrder(OTHER_BUYER, order.id()))
                .isInstanceOf(BusinessException.class).hasMessageContaining("订单不存在");
        assertThat(bed.buyer.listMine(OTHER_BUYER, new PageWindow(0, 20)).content()).isEmpty();
    }

    @Test
    void theBuyerSendsTheGoodsBackAndTheShopkeeperIsTold() {
        ShopOrder order = bed.shippedOrder(PaymentMethod.BALANCE);
        AfterSaleView view = bed.buyer.request(BUYER, order.id(), RETURN_AND_REFUND, "尺寸不合适");
        bed.merchant.approve(SHOPKEEPER, view.id());

        AfterSaleView shipped = bed.buyer.shipReturn(BUYER, view.id(), "中通快递", "ZT3003");

        assertThat(shipped.status()).isEqualTo(AfterSaleStatus.RETURN_SHIPPED);
        assertThat(shipped.returnTrackingNo()).isEqualTo("ZT3003");
        assertThat(bed.notifications.eventsFor(SHOPKEEPER)).containsExactly(
                Event.MERCHANT_AFTER_SALE_REQUESTED, Event.MERCHANT_AFTER_SALE_RETURN_SHIPPED);
    }

    @Test
    void theBuyerSeesTheWholeStoryOfTheirRequest() {
        ShopOrder order = bed.paidOrder(PaymentMethod.BALANCE);
        AfterSaleView view = bed.buyer.request(BUYER, order.id(), REFUND_ONLY, "拍错了");
        bed.merchant.reject(SHOPKEEPER, view.id(), "已经打包");
        bed.buyer.escalate(BUYER, view.id());

        AfterSaleDetail detail = bed.buyer.get(BUYER, view.id());

        assertThat(detail.afterSale().status()).isEqualTo(AfterSaleStatus.ESCALATED);
        assertThat(detail.timeline()).extracting(event -> event.to()).containsExactly(
                AfterSaleStatus.REQUESTED, AfterSaleStatus.REJECTED, AfterSaleStatus.ESCALATED);
        assertThat(detail.timeline().get(1).note()).isEqualTo("已经打包");
        assertThat(detail.refunds()).isEmpty();
        assertThat(bed.buyer.ofOrder(BUYER, order.id())).extracting(AfterSaleView::id).containsExactly(view.id());
        assertThat(bed.buyer.listMine(BUYER, new PageWindow(0, 20)).content()).extracting(AfterSaleView::id)
                .containsExactly(view.id());
    }
}
