package com.eypasoft.euframe.commerce.aftersale.application;

import com.eypasoft.euframe.commerce.application.port.in.AfterSaleView;
import com.eypasoft.euframe.commerce.aftersale.domain.AfterSale;
import com.eypasoft.euframe.commerce.domain.AfterSaleStatus;
import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.domain.PaymentMethod;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderNotificationPort.Event;
import com.eypasoft.euframe.commerce.order.domain.OrderActor;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.common.service.ScheduledTaskRunner;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static com.eypasoft.euframe.commerce.aftersale.application.AfterSaleTestBed.BUYER;
import static com.eypasoft.euframe.commerce.aftersale.application.AfterSaleTestBed.SHOPKEEPER;
import static com.eypasoft.euframe.commerce.domain.AfterSaleType.REFUND_ONLY;
import static com.eypasoft.euframe.commerce.domain.AfterSaleType.RETURN_AND_REFUND;
import static org.assertj.core.api.Assertions.assertThat;

class AfterSaleTimeoutJobTest {

    private static final ScheduledTaskRunner RUN_NOW = (name, lease, task) -> {
        task.run();
        return true;
    };

    private final AfterSaleTestBed bed = new AfterSaleTestBed();
    private final AfterSaleTimeoutJob job = new AfterSaleTimeoutJob(bed.afterSales, bed.workflow, RUN_NOW, bed.clock);

    private AfterSale stored(AfterSaleView view) {
        return bed.afterSales.findById(view.id()).orElseThrow();
    }

    @Test
    void nothingMovesBeforeTheDeadline() {
        ShopOrder order = bed.paidOrder(PaymentMethod.BALANCE);
        AfterSaleView view = bed.buyer.request(BUYER, order.id(), REFUND_ONLY, "拍错了");
        bed.clock.advance(AfterSale.MERCHANT_ANSWER_WINDOW.minusMinutes(1));

        job.sweep();

        assertThat(stored(view).status()).isEqualTo(AfterSaleStatus.REQUESTED);
    }

    @Test
    void aShopThatNeverAnswersIsTakenAsAgreeingAndTheBuyerGetsTheMoney() {
        ShopOrder order = bed.paidOrder(PaymentMethod.BALANCE);
        AfterSaleView view = bed.buyer.request(BUYER, order.id(), REFUND_ONLY, "拍错了");
        bed.clock.advance(AfterSale.MERCHANT_ANSWER_WINDOW);

        job.sweep();

        assertThat(stored(view).status()).isEqualTo(AfterSaleStatus.REFUNDED);
        assertThat(bed.order(order.id()).status()).isEqualTo(OrderStatus.REFUNDED);
        assertThat(bed.afterSales.findEvents(view.id())).filteredOn(event -> event.actor() == OrderActor.SYSTEM)
                .first().satisfies(event -> assertThat(event.note()).isEqualTo("店主逾期未答复，视为同意"));
        assertThat(bed.notifications.eventsFor(BUYER)).containsExactly(Event.ORDER_REFUNDED);
    }

    @Test
    void aRejectionNobodyEscalatesIsClosed() {
        ShopOrder order = bed.paidOrder(PaymentMethod.BALANCE);
        AfterSaleView view = bed.buyer.request(BUYER, order.id(), REFUND_ONLY, "拍错了");
        bed.merchant.reject(SHOPKEEPER, view.id(), "已经打包");
        bed.clock.advance(AfterSale.ESCALATION_WINDOW);

        job.sweep();

        assertThat(stored(view).status()).isEqualTo(AfterSaleStatus.CLOSED);
        assertThat(bed.notifications.published()).last().satisfies(notice -> {
            assertThat(notice.event()).isEqualTo(Event.AFTER_SALE_CLOSED);
            assertThat(notice.details()).containsEntry("note", "买家逾期未申请平台介入，售后关闭");
        });
        assertThat(bed.order(order.id()).status()).isEqualTo(OrderStatus.PAID);
    }

    @Test
    void goodsNeverSentBackCloseTheRequestWithoutAnyRefund() {
        ShopOrder order = bed.shippedOrder(PaymentMethod.BALANCE);
        AfterSaleView view = bed.buyer.request(BUYER, order.id(), RETURN_AND_REFUND, "不合适");
        bed.merchant.approve(SHOPKEEPER, view.id());
        bed.clock.advance(AfterSale.RETURN_SHIPPING_WINDOW);

        job.sweep();

        assertThat(stored(view).status()).isEqualTo(AfterSaleStatus.CLOSED);
        assertThat(bed.refunds.all()).isEmpty();
    }

    @Test
    void aReturnTheShopNeverConfirmsIsRefundedAnyway() {
        ShopOrder order = bed.shippedOrder(PaymentMethod.CASH);
        AfterSaleView view = bed.buyer.request(BUYER, order.id(), RETURN_AND_REFUND, "不合适");
        bed.merchant.approve(SHOPKEEPER, view.id());
        bed.buyer.shipReturn(BUYER, view.id(), "中通快递", "ZT3003");
        bed.clock.advance(AfterSale.RETURN_RECEIPT_WINDOW.plus(Duration.ofMinutes(1)));

        job.sweep();

        assertThat(stored(view).status()).isEqualTo(AfterSaleStatus.REFUNDED);
        // 现金退款在那一单的事务提交之后调通道
        assertThat(bed.epay.refundRequests()).hasSize(1);
        assertThat(bed.order(order.id()).status()).isEqualTo(OrderStatus.REFUNDED);
    }

    @Test
    void aSilentShopWithoutAReturnAddressRefundsWithoutTheReturn() {
        bed.returnAddresses.clear(AfterSaleTestBed.MERCHANT);
        ShopOrder order = bed.shippedOrder(PaymentMethod.BALANCE);
        AfterSaleView view = bed.buyer.request(BUYER, order.id(), RETURN_AND_REFUND, "不合适");
        bed.clock.advance(AfterSale.MERCHANT_ANSWER_WINDOW);

        job.sweep();

        // 没地方寄、店主又不答复：买家的钱不能就这么卡着
        assertThat(stored(view).status()).isEqualTo(AfterSaleStatus.REFUNDED);
        assertThat(bed.afterSales.findEvents(view.id())).filteredOn(event -> event.actor() == OrderActor.SYSTEM)
                .first().satisfies(event -> assertThat(event.note())
                        .isEqualTo("店主逾期未答复，视为同意；店铺没有设置退货地址，不必寄回，直接退款"));
    }

    @Test
    void aSweepLeavesWhatIsNotDueAlone() {
        ShopOrder early = bed.paidOrder(PaymentMethod.BALANCE);
        AfterSaleView due = bed.buyer.request(BUYER, early.id(), REFUND_ONLY, "拍错了");
        bed.clock.advance(Duration.ofHours(47));
        ShopOrder late = bed.paidOrder(PaymentMethod.BALANCE);
        AfterSaleView notYet = bed.buyer.request(BUYER, late.id(), REFUND_ONLY, "也拍错了");
        bed.clock.advance(Duration.ofHours(1));

        job.sweep();

        assertThat(stored(due).status()).isEqualTo(AfterSaleStatus.REFUNDED);
        assertThat(stored(notYet).status()).isEqualTo(AfterSaleStatus.REQUESTED);
    }
}
