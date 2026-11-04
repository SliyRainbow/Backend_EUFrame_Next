package com.eypasoft.euframe.commerce.aftersale.application;

import com.eypasoft.euframe.commerce.application.port.in.AfterSaleDetail;
import com.eypasoft.euframe.commerce.application.port.in.AfterSaleEventView;
import com.eypasoft.euframe.commerce.application.port.in.AfterSaleView;
import com.eypasoft.euframe.commerce.application.port.in.RefundView;
import com.eypasoft.euframe.commerce.domain.AfterSaleStatus;
import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.domain.PaymentMethod;
import com.eypasoft.euframe.commerce.domain.RefundProgress;
import com.eypasoft.euframe.commerce.domain.RefundStatus;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderNotificationPort.Event;
import com.eypasoft.euframe.commerce.order.domain.OrderActor;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.commerce.payment.application.FakeEpayClient;
import com.eypasoft.euframe.commerce.payment.application.port.out.EpayClient.RefundOutcome;
import com.eypasoft.euframe.commerce.payment.domain.PaymentAttempt;
import com.eypasoft.euframe.commerce.payment.domain.PaymentAttemptStatus;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageWindow;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static com.eypasoft.euframe.commerce.aftersale.application.AfterSaleTestBed.ADMIN;
import static com.eypasoft.euframe.commerce.aftersale.application.AfterSaleTestBed.BUYER;
import static com.eypasoft.euframe.commerce.aftersale.application.AfterSaleTestBed.SHOPKEEPER;
import static com.eypasoft.euframe.commerce.domain.AfterSaleType.REFUND_ONLY;
import static com.eypasoft.euframe.commerce.domain.AfterSaleType.RETURN_AND_REFUND;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

class AfterSaleArbitrationServiceTest {

    private final AfterSaleTestBed bed = new AfterSaleTestBed();

    /** 买家申请、店主拒绝、买家申请平台介入。 */
    private AfterSaleView escalated(ShopOrder order) {
        AfterSaleView view = bed.buyer.request(BUYER, order.id(), REFUND_ONLY, "没收到货");
        bed.merchant.reject(SHOPKEEPER, view.id(), "物流显示已签收");
        return bed.buyer.escalate(BUYER, view.id());
    }

    /** 现金单的售后退款没退成，等平台处理。 */
    private AfterSaleView refundStuck(ShopOrder order, RefundOutcome outcome) {
        AfterSaleView view = bed.buyer.request(BUYER, order.id(), REFUND_ONLY, "拍错了");
        bed.epay.answerRefunds(outcome, outcome == RefundOutcome.UNKNOWN ? "通道超时" : "商户余额不足");
        bed.merchant.approve(SHOPKEEPER, view.id());
        return view;
    }

    // ------------------------------------------------------------------
    // 裁定
    // ------------------------------------------------------------------

    @Test
    void thePlatformSeesWhatAwaitsItsDecision() {
        ShopOrder order = bed.paidOrder(PaymentMethod.BALANCE);
        AfterSaleView view = escalated(order);

        assertThat(bed.platform.list(AfterSaleStatus.ESCALATED, new PageWindow(0, 20)).content())
                .extracting(AfterSaleView::id).containsExactly(view.id());
        AfterSaleDetail detail = bed.platform.get(view.id());
        assertThat(detail.timeline()).extracting(event -> event.actor()).containsExactly("BUYER", "MERCHANT", "BUYER");
    }

    @Test
    void upholdingTheBuyerRefundsLikeTheShopAgreeing() {
        ShopOrder order = bed.shippedOrder(PaymentMethod.BALANCE);
        AfterSaleView view = escalated(order);

        AfterSaleView upheld = bed.platform.uphold(view.id(), ADMIN, "物流签收照片不是买家本人");

        assertThat(upheld.status()).isEqualTo(AfterSaleStatus.REFUNDED);
        assertThat(bed.order(order.id()).status()).isEqualTo(OrderStatus.REFUNDED);
        assertThat(bed.afterSales.findEvents(view.id())).filteredOn(event -> event.actor() == OrderActor.ADMIN)
                .singleElement().satisfies(event -> {
                    assertThat(event.actorId()).isEqualTo(ADMIN);
                    assertThat(event.note()).isEqualTo("物流签收照片不是买家本人");
                });
    }

    @Test
    void upholdingAReturnForAShopWithoutAnAddressRefundsStraightAway() {
        ShopOrder order = bed.shippedOrder(PaymentMethod.BALANCE);
        AfterSaleView view = bed.buyer.request(BUYER, order.id(), RETURN_AND_REFUND, "破损");
        bed.merchant.reject(SHOPKEEPER, view.id(), "包装完好");
        bed.buyer.escalate(BUYER, view.id());
        bed.returnAddresses.clear(AfterSaleTestBed.MERCHANT);

        AfterSaleView upheld = bed.platform.uphold(view.id(), ADMIN, "破损照片清楚");

        assertThat(upheld.status()).isEqualTo(AfterSaleStatus.REFUNDED);
        assertThat(bed.afterSales.findEvents(view.id())).filteredOn(event -> event.actor() == OrderActor.ADMIN)
                .singleElement().satisfies(event -> assertThat(event.note())
                        .isEqualTo("破损照片清楚；店铺没有设置退货地址，不必寄回，直接退款"));
    }

    @Test
    void upholdingAReturnSendsTheBuyerToTheShopsAddress() {
        ShopOrder order = bed.shippedOrder(PaymentMethod.BALANCE);
        AfterSaleView view = bed.buyer.request(BUYER, order.id(), RETURN_AND_REFUND, "破损");
        bed.merchant.reject(SHOPKEEPER, view.id(), "包装完好");
        bed.buyer.escalate(BUYER, view.id());

        AfterSaleView upheld = bed.platform.uphold(view.id(), ADMIN, null);

        assertThat(upheld.status()).isEqualTo(AfterSaleStatus.AWAITING_RETURN);
        assertThat(upheld.returnReceiverAddress()).contains("文一西路");
    }

    @Test
    void denyingClosesTheRequestAndTellsTheBuyerWhy() {
        ShopOrder order = bed.shippedOrder(PaymentMethod.BALANCE);
        AfterSaleView view = escalated(order);

        AfterSaleView denied = bed.platform.deny(view.id(), ADMIN, "签收记录与买家地址一致");

        assertThat(denied.status()).isEqualTo(AfterSaleStatus.CLOSED);
        assertThat(denied.resolutionNote()).isEqualTo("签收记录与买家地址一致");
        assertThat(bed.order(order.id()).status()).isEqualTo(OrderStatus.SHIPPED);
        assertThat(bed.notifications.published()).last().satisfies(notice -> {
            assertThat(notice.event()).isEqualTo(Event.AFTER_SALE_CLOSED);
            assertThat(notice.details()).containsEntry("note", "签收记录与买家地址一致");
        });
    }

    @Test
    void thePlatformOnlyDecidesWhatWasEscalated() {
        ShopOrder order = bed.paidOrder(PaymentMethod.BALANCE);
        AfterSaleView view = bed.buyer.request(BUYER, order.id(), REFUND_ONLY, "拍错了");

        // 还在等店主答复：平台不越过店主
        assertThatThrownBy(() -> bed.platform.uphold(view.id(), ADMIN, null)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> bed.platform.deny(view.id(), ADMIN, "不退")).isInstanceOf(BusinessException.class);
    }

    // ------------------------------------------------------------------
    // 退款没退成
    // ------------------------------------------------------------------

    @Test
    void aRejectedRefundIsRetriedOnceTheCauseIsFixed() {
        ShopOrder order = bed.paidOrder(PaymentMethod.CASH);
        AfterSaleView view = refundStuck(order, RefundOutcome.REJECTED);
        bed.epay.answerRefunds(RefundOutcome.SUCCEEDED, "退款成功");

        AfterSaleView retried = bed.platform.retryRefund(view.id(), ADMIN);

        assertThat(retried.status()).isEqualTo(AfterSaleStatus.REFUNDED);
        assertThat(bed.epay.refundRequests()).hasSize(2);
        assertThat(bed.refunds.all()).extracting(refund -> refund.status())
                .containsExactly(RefundStatus.FAILED, RefundStatus.SUCCEEDED);
        assertThat(bed.order(order.id()).status()).isEqualTo(OrderStatus.REFUNDED);
    }

    @Test
    void aRefundThatWentThroughIsNotRetried() {
        ShopOrder order = bed.paidOrder(PaymentMethod.BALANCE);
        AfterSaleView view = bed.buyer.request(BUYER, order.id(), REFUND_ONLY, "拍错了");
        bed.merchant.approve(SHOPKEEPER, view.id());

        assertThatThrownBy(() -> bed.platform.retryRefund(view.id(), ADMIN))
                .isInstanceOf(BusinessException.class).hasMessageContaining("不在退款中");
    }

    @Test
    void anUnclearRefundFoundRefundedInTheChannelClosesEverything() {
        ShopOrder order = bed.paidOrder(PaymentMethod.CASH);
        AfterSaleView view = refundStuck(order, RefundOutcome.UNKNOWN);
        RefundView unclear = bed.platform.refunds(RefundStatus.UNKNOWN, new PageWindow(0, 20)).content().getFirst();
        assertThat(unclear.channelTradeNo()).isEqualTo(FakeEpayClient.TRADE_NO);
        assertThat(unclear.orderNo()).isEqualTo(order.orderNo());

        RefundView resolved = bed.platform.resolveRefund(unclear.id(), ADMIN, true, "通道后台显示 10-01 已退款");

        assertThat(resolved.status()).isEqualTo(RefundStatus.SUCCEEDED);
        assertThat(bed.afterSales.findById(view.id()).orElseThrow().status()).isEqualTo(AfterSaleStatus.REFUNDED);
        assertThat(bed.order(order.id()).status()).isEqualTo(OrderStatus.REFUNDED);
        assertThat(bed.afterSales.findEvents(view.id())).last().satisfies(event -> {
            assertThat(event.actor()).isEqualTo(OrderActor.ADMIN);
            assertThat(event.note()).contains("通道后台显示 10-01 已退款");
        });
        // 人工核对不会再调一次通道
        assertThat(bed.epay.refundRequests()).hasSize(1);
        assertThat(bed.notifications.eventsFor(BUYER)).contains(Event.ORDER_REFUNDED);
    }

    @Test
    void anUnclearRefundFoundNotRefundedCanThenBeRetried() {
        ShopOrder order = bed.paidOrder(PaymentMethod.CASH);
        AfterSaleView view = refundStuck(order, RefundOutcome.UNKNOWN);
        long unclear = bed.refunds.all().getFirst().id();

        bed.platform.resolveRefund(unclear, ADMIN, false, "通道后台查无此退款");
        bed.epay.answerRefunds(RefundOutcome.SUCCEEDED, "退款成功");
        AfterSaleView retried = bed.platform.retryRefund(view.id(), ADMIN);

        assertThat(retried.status()).isEqualTo(AfterSaleStatus.REFUNDED);
        assertThat(bed.epay.refundRequests()).hasSize(2);
        // 退款中途的每一步都说清楚是哪种进展：买家与店主看得懂钱卡在哪
        List<AfterSaleEventView> timeline = bed.platform.get(view.id()).timeline();
        assertThat(timeline).filteredOn(event -> event.refundProgress() != null)
                .extracting(AfterSaleEventView::refundProgress, AfterSaleEventView::actor)
                .containsExactly(tuple(RefundProgress.UNKNOWN, "SYSTEM"), tuple(RefundProgress.FAILED, "ADMIN"),
                        tuple(RefundProgress.RETRIED, "ADMIN"));
        assertThat(timeline).filteredOn(event -> event.from() != event.to())
                .allSatisfy(event -> assertThat(event.refundProgress()).isNull());
    }

    @Test
    void anOldFailureCannotBeCountedAsRefundedOnceALaterRefundIsLive() {
        ShopOrder order = bed.paidOrder(PaymentMethod.CASH);
        AfterSaleView view = refundStuck(order, RefundOutcome.REJECTED);
        long failed = bed.refunds.all().getFirst().id();
        bed.epay.answerRefunds(RefundOutcome.UNKNOWN, "通道超时");
        bed.platform.retryRefund(view.id(), ADMIN);

        // 同一笔钱上已有一笔在途的退款：再把旧的记成已退，就可能把钱算退了两遍
        assertThatThrownBy(() -> bed.platform.resolveRefund(failed, ADMIN, true, "手工退了"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("之后又发起过退款");
    }

    // ------------------------------------------------------------------
    // 没能入账的现金
    // ------------------------------------------------------------------

    /** 订单取消之后，买家在旧支付页付的钱。 */
    private PaymentAttempt unappliedPayment() {
        ShopOrder order = bed.paidOrder(PaymentMethod.BALANCE);
        PaymentAttempt late = PaymentAttempt.create(order.orderNo() + "-late0001", order.id(), order.totalAmount());
        late.recordUnapplied("T-LATE", null, bed.clock.instant());
        return bed.attempts.save(late);
    }

    @Test
    void unappliedCashGoesBackTheWayItCame() {
        PaymentAttempt late = unappliedPayment();

        RefundView refund = bed.platform.refundUnappliedCash(late.payNo(), ADMIN);

        assertThat(refund.status()).isEqualTo(RefundStatus.SUCCEEDED);
        assertThat(refund.afterSaleId()).isNull();
        assertThat(refund.payNo()).isEqualTo(late.payNo());
        assertThat(bed.epay.refundRequests()).containsExactly(
                new FakeEpayClient.RefundRequest("T-LATE", new BigDecimal("79.80")));
        assertThat(bed.attempts.findByPayNo(late.payNo()).orElseThrow().status())
                .isEqualTo(PaymentAttemptStatus.RETURNED);
        assertThat(bed.notifications.eventsFor(BUYER)).containsExactly(Event.ORDER_PAYMENT_RETURNED);
        // 订单本身不受影响：那笔钱从没结清过它
        assertThat(bed.order(late.orderId()).status()).isEqualTo(OrderStatus.PAID);
        assertThat(bed.platform.refundsOfOrder(late.orderId())).extracting(RefundView::id).containsExactly(refund.id());
    }

    @Test
    void unappliedCashIsReturnedOnlyOnce() {
        PaymentAttempt late = unappliedPayment();
        bed.platform.refundUnappliedCash(late.payNo(), ADMIN);

        assertThatThrownBy(() -> bed.platform.refundUnappliedCash(late.payNo(), ADMIN))
                .isInstanceOf(BusinessException.class).hasMessageContaining("已经退回");
        assertThat(bed.epay.refundRequests()).hasSize(1);
    }

    @Test
    void moneyThatSettledAnOrderIsNotReturnedThisWay() {
        ShopOrder order = bed.paidOrder(PaymentMethod.CASH);
        String payNo = bed.attempts.findByOrder(order.id()).getFirst().payNo();

        assertThatThrownBy(() -> bed.platform.refundUnappliedCash(payNo, ADMIN))
                .isInstanceOf(BusinessException.class).hasMessageContaining("不需要退回");
        assertThat(bed.epay.refundRequests()).isEmpty();
    }

    @Test
    void anUnclearReturnBlocksASecondOne() {
        PaymentAttempt late = unappliedPayment();
        bed.epay.answerRefunds(RefundOutcome.UNKNOWN, "通道超时");
        bed.platform.refundUnappliedCash(late.payNo(), ADMIN);

        assertThatThrownBy(() -> bed.platform.refundUnappliedCash(late.payNo(), ADMIN))
                .isInstanceOf(BusinessException.class).hasMessageContaining("结果不明");
        assertThat(bed.epay.refundRequests()).hasSize(1);
    }
}
