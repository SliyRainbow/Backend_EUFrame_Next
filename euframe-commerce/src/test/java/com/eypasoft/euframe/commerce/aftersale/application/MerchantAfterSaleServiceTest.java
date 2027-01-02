package com.eypasoft.euframe.commerce.aftersale.application;

import com.eypasoft.euframe.commerce.aftersale.domain.Refund;
import com.eypasoft.euframe.commerce.application.port.in.AfterSaleView;
import com.eypasoft.euframe.commerce.domain.AfterSaleStatus;
import com.eypasoft.euframe.commerce.domain.AfterSaleType;
import com.eypasoft.euframe.commerce.domain.MerchantStatus;
import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.domain.PaymentMethod;
import com.eypasoft.euframe.commerce.domain.RefundStatus;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderNotificationPort.Event;
import com.eypasoft.euframe.commerce.order.domain.Consignee;
import com.eypasoft.euframe.commerce.order.domain.OrderLine;
import com.eypasoft.euframe.commerce.order.domain.OrderTestFixtures;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.commerce.payment.application.FakeEpayClient;
import com.eypasoft.euframe.commerce.payment.application.port.out.EpayClient.RefundOutcome;
import com.eypasoft.euframe.commerce.payment.domain.PaymentAttempt;
import com.eypasoft.euframe.commerce.product.application.port.out.StockPort;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageWindow;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static com.eypasoft.euframe.commerce.aftersale.application.AfterSaleTestBed.BUYER;
import static com.eypasoft.euframe.commerce.aftersale.application.AfterSaleTestBed.SHOPKEEPER;
import static com.eypasoft.euframe.commerce.aftersale.application.AfterSaleTestBed.SKU;
import static com.eypasoft.euframe.commerce.domain.AfterSaleType.REFUND_ONLY;
import static com.eypasoft.euframe.commerce.domain.AfterSaleType.RETURN_AND_REFUND;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class MerchantAfterSaleServiceTest {

    private final AfterSaleTestBed bed = new AfterSaleTestBed();

    private AfterSaleView requested(ShopOrder order, AfterSaleType type) {
        return bed.buyer.request(BUYER, order.id(), type, "不想要了");
    }

    // ------------------------------------------------------------------
    // 同意：积分、余额当场退完
    // ------------------------------------------------------------------

    @Test
    void anImportedGatewayReceiptCannotBeRefundedThroughTheCurrentGateway() {
        ShopOrder order = bed.paidOrder(PaymentMethod.CASH);
        PaymentAttempt receipt = bed.attempts.findByOrder(order.id()).getFirst();
        bed.attempts.save(PaymentAttempt.rehydrate(receipt.id(), receipt.payNo(), receipt.orderId(),
                "EPAY_WECHAT", receipt.amount(), receipt.status(), receipt.channelTradeNo(),
                receipt.rawNotify(), receipt.notifyCount(), receipt.paidAt()));
        AfterSaleView view = requested(order, REFUND_ONLY);

        assertThatThrownBy(() -> bed.merchant.approve(SHOPKEEPER, view.id()))
                .isInstanceOf(BusinessException.class).hasMessageContaining("尚未接入自动退款");
        assertThat(bed.epay.refundRequests()).isEmpty();
        assertThat(bed.refunds.all()).isEmpty();
        verifyNoInteractions(bed.wallet);
        assertThat(bed.order(order.id()).status()).isEqualTo(OrderStatus.PAID);
        assertThat(bed.stock.stockOf(SKU)).isEqualTo(10);
    }

    @Test
    void approvingAnUnshippedPointsOrderGivesThePointsBackAndRestocks() {
        ShopOrder order = bed.paidOrder(PaymentMethod.POINTS);
        AfterSaleView view = requested(order, REFUND_ONLY);

        AfterSaleView approved = bed.merchant.approve(SHOPKEEPER, view.id());

        assertThat(approved.status()).isEqualTo(AfterSaleStatus.REFUNDED);
        Refund refund = bed.refunds.all().getFirst();
        assertThat(refund.status()).isEqualTo(RefundStatus.SUCCEEDED);
        assertThat(refund.points()).isEqualTo(800L);
        // 退款单号就是钱包的幂等键：重放不会退两遍
        verify(bed.wallet).refundPoints(eq(BUYER), eq(800L), eq(RefundExecutor.WALLET_BUSINESS_TYPE),
                eq(refund.refundNo()), anyString());
        assertThat(bed.order(order.id()).status()).isEqualTo(OrderStatus.REFUNDED);
        // 货没发出去：库存加回来
        assertThat(bed.stock.stockOf(SKU)).isEqualTo(12);
        assertThat(bed.notifications.eventsFor(BUYER)).containsExactly(Event.ORDER_REFUNDED);
        assertThat(bed.orders.findEvents(order.id())).last().satisfies(event -> {
            assertThat(event.from()).isEqualTo(OrderStatus.PAID);
            assertThat(event.to()).isEqualTo(OrderStatus.REFUNDED);
            assertThat(event.note()).contains("800 积分").contains(refund.refundNo());
        });
    }

    @Test
    void approvingAShippedBalanceOrderPutsTheMoneyBackButNotTheStock() {
        ShopOrder order = bed.shippedOrder(PaymentMethod.BALANCE);
        AfterSaleView view = requested(order, REFUND_ONLY);

        bed.merchant.approve(SHOPKEEPER, view.id());

        Refund refund = bed.refunds.all().getFirst();
        verify(bed.wallet).creditBalance(eq(BUYER), eq(new BigDecimal("79.80")),
                eq(RefundExecutor.WALLET_BUSINESS_TYPE), eq(refund.refundNo()), anyString());
        assertThat(bed.order(order.id()).status()).isEqualTo(OrderStatus.REFUNDED);
        // 货已经在路上：库存不动
        assertThat(bed.stock.stockOf(SKU)).isEqualTo(10);
    }

    @Test
    void approvingAReturnAsksTheBuyerToSendItBack() {
        ShopOrder order = bed.shippedOrder(PaymentMethod.BALANCE);
        AfterSaleView view = requested(order, RETURN_AND_REFUND);

        AfterSaleView approved = bed.merchant.approve(SHOPKEEPER, view.id());

        assertThat(approved.status()).isEqualTo(AfterSaleStatus.AWAITING_RETURN);
        assertThat(approved.dueAt()).isNotNull();
        // 买家得知道寄到哪：店铺的退货地址随同意一起告诉他
        assertThat(approved.returnReceiverName()).isEqualTo("售后部");
        assertThat(approved.returnReceiverPhone()).isEqualTo("0571-88880000");
        assertThat(approved.returnReceiverAddress()).isEqualTo("浙江省杭州市余杭区文一西路 1 号 3 号仓");
        assertThat(bed.refunds.all()).isEmpty();
        verifyNoInteractions(bed.wallet);
        assertThat(bed.notifications.eventsFor(BUYER)).containsExactly(Event.AFTER_SALE_APPROVED);
    }

    @Test
    void aReturnCannotBeApprovedBeforeTheShopSaysWhereToSendIt() {
        ShopOrder order = bed.shippedOrder(PaymentMethod.BALANCE);
        AfterSaleView view = requested(order, RETURN_AND_REFUND);
        bed.returnAddresses.clear(AfterSaleTestBed.MERCHANT);

        // 店主亲手同意，不能变成「不必寄回」：先去填地址
        assertThatThrownBy(() -> bed.merchant.approve(SHOPKEEPER, view.id()))
                .isInstanceOf(BusinessException.class).hasMessageContaining("退货地址");
        assertThat(bed.afterSales.findById(view.id()).orElseThrow().status()).isEqualTo(AfterSaleStatus.REQUESTED);
        verifyNoInteractions(bed.wallet);
    }

    @Test
    void theAddressTheBuyerWasGivenDoesNotMoveWithTheShop() {
        ShopOrder order = bed.shippedOrder(PaymentMethod.BALANCE);
        AfterSaleView view = requested(order, RETURN_AND_REFUND);
        bed.merchant.approve(SHOPKEEPER, view.id());

        bed.returnAddressSettings.save(SHOPKEEPER, new Consignee("新仓", "13900000000", "江苏省", "苏州市", null,
                "工业园区 2 号", null));

        // 买家可能已经照着旧地址寄出了
        assertThat(bed.merchant.get(SHOPKEEPER, view.id()).afterSale().returnReceiverName()).isEqualTo("售后部");
    }

    @Test
    void theShopkeeperKeepsOneReturnAddress() {
        Consignee moved = new Consignee("新仓", "13900000000", "江苏省", "苏州市", null, "工业园区 2 号", "215000");

        bed.returnAddressSettings.save(SHOPKEEPER, moved);

        assertThat(bed.returnAddressSettings.get(SHOPKEEPER)).contains(moved);
        // 不是店主的人没有退货地址可看
        assertThatThrownBy(() -> bed.returnAddressSettings.get(98L)).isInstanceOf(BusinessException.class);
    }

    @Test
    void aClosedShopCannotChangeItsReturnAddress() {
        AfterSaleTestBed closedShop = new AfterSaleTestBed(MerchantStatus.CLOSED);

        assertThatThrownBy(() -> closedShop.returnAddressSettings.save(SHOPKEEPER, AfterSaleTestBed.RETURN_ADDRESS))
                .isInstanceOf(BusinessException.class).hasMessageContaining("已关闭");
        // 暂停的店还要答复售后：地址照样能改
        AfterSaleTestBed suspended = new AfterSaleTestBed(MerchantStatus.SUSPENDED);
        assertThat(suspended.returnAddressSettings.save(SHOPKEEPER, AfterSaleTestBed.RETURN_ADDRESS))
                .isEqualTo(AfterSaleTestBed.RETURN_ADDRESS);
    }

    @Test
    void receivingTheReturnRefunds() {
        ShopOrder order = bed.shippedOrder(PaymentMethod.BALANCE);
        AfterSaleView view = requested(order, RETURN_AND_REFUND);
        bed.merchant.approve(SHOPKEEPER, view.id());
        bed.buyer.shipReturn(BUYER, view.id(), "中通快递", "ZT3003");

        AfterSaleView received = bed.merchant.receiveReturn(SHOPKEEPER, view.id());

        assertThat(received.status()).isEqualTo(AfterSaleStatus.REFUNDED);
        assertThat(bed.order(order.id()).status()).isEqualTo(OrderStatus.REFUNDED);
    }

    // ------------------------------------------------------------------
    // 现金：调通道
    // ------------------------------------------------------------------

    @Test
    void aCashOrderIsRefundedThroughTheChannelByItsTradeNumber() {
        ShopOrder order = bed.paidOrder(PaymentMethod.CASH);
        AfterSaleView view = requested(order, REFUND_ONLY);

        AfterSaleView approved = bed.merchant.approve(SHOPKEEPER, view.id());

        assertThat(bed.epay.refundRequests()).containsExactly(
                new FakeEpayClient.RefundRequest(FakeEpayClient.TRADE_NO, new BigDecimal("79.80")));
        assertThat(approved.status()).isEqualTo(AfterSaleStatus.REFUNDED);
        assertThat(bed.refunds.all()).singleElement().satisfies(refund -> {
            assertThat(refund.status()).isEqualTo(RefundStatus.SUCCEEDED);
            assertThat(refund.channelResponse()).containsEntry("msg", "退款成功");
        });
        assertThat(bed.order(order.id()).status()).isEqualTo(OrderStatus.REFUNDED);
        verifyNoInteractions(bed.wallet);
    }

    @Test
    void aRejectedChannelRefundLeavesTheMoneyAndTheRequestForThePlatform() {
        ShopOrder order = bed.paidOrder(PaymentMethod.CASH);
        AfterSaleView view = requested(order, REFUND_ONLY);
        bed.epay.answerRefunds(RefundOutcome.REJECTED, "商户未开启退款API");

        AfterSaleView approved = bed.merchant.approve(SHOPKEEPER, view.id());

        assertThat(approved.status()).isEqualTo(AfterSaleStatus.REFUNDING);
        assertThat(bed.refunds.all()).singleElement().satisfies(refund -> {
            assertThat(refund.status()).isEqualTo(RefundStatus.FAILED);
            assertThat(refund.failureReason()).isEqualTo("商户未开启退款API");
        });
        assertThat(bed.order(order.id()).status()).isEqualTo(OrderStatus.PAID);
        assertThat(bed.afterSales.findEvents(view.id())).last().satisfies(event ->
                assertThat(event.note()).contains("没有成功").contains("商户未开启退款API"));
        assertThat(bed.notifications.eventsFor(BUYER)).doesNotContain(Event.ORDER_REFUNDED);
    }

    @Test
    void anUnclearChannelAnswerIsNeverRetriedByItself() {
        ShopOrder order = bed.paidOrder(PaymentMethod.CASH);
        AfterSaleView view = requested(order, REFUND_ONLY);
        bed.epay.answerRefunds(RefundOutcome.UNKNOWN, "通道超时");

        bed.merchant.approve(SHOPKEEPER, view.id());

        assertThat(bed.refunds.all()).singleElement().satisfies(refund ->
                assertThat(refund.status()).isEqualTo(RefundStatus.UNKNOWN));
        assertThat(bed.epay.refundRequests()).hasSize(1);
        // 不明的那一笔挡着：重退必须先核对
        assertThatThrownBy(() -> bed.platform.retryRefund(view.id(), AfterSaleTestBed.ADMIN))
                .isInstanceOf(BusinessException.class).hasMessageContaining("结果不明");
        assertThat(bed.epay.refundRequests()).hasSize(1);
    }

    @Test
    void withoutAChannelNothingIsSentAndTheRefundIsMarkedAsNotDone() {
        ShopOrder order = bed.paidOrder(PaymentMethod.CASH);
        AfterSaleView view = requested(order, REFUND_ONLY);
        bed.channelConfigured(false);

        bed.merchant.approve(SHOPKEEPER, view.id());

        assertThat(bed.epay.refundRequests()).isEmpty();
        assertThat(bed.refunds.all()).singleElement().satisfies(refund -> {
            assertThat(refund.status()).isEqualTo(RefundStatus.FAILED);
            assertThat(refund.failureReason()).isEqualTo("支付通道未配置");
        });
    }

    // ------------------------------------------------------------------
    // 拒绝与权限
    // ------------------------------------------------------------------

    @Test
    void aRejectionTellsTheBuyerWhy() {
        ShopOrder order = bed.paidOrder(PaymentMethod.BALANCE);
        AfterSaleView view = requested(order, REFUND_ONLY);

        AfterSaleView rejected = bed.merchant.reject(SHOPKEEPER, view.id(), "已经打包发出");

        assertThat(rejected.status()).isEqualTo(AfterSaleStatus.REJECTED);
        assertThat(rejected.resolutionNote()).isEqualTo("已经打包发出");
        assertThat(bed.notifications.published()).last().satisfies(notice -> {
            assertThat(notice.recipientId()).isEqualTo(BUYER);
            assertThat(notice.event()).isEqualTo(Event.AFTER_SALE_REJECTED);
            assertThat(notice.details()).containsEntry("note", "已经打包发出")
                    // 点开通知直接落到这张售后单
                    .containsEntry("afterSaleId", String.valueOf(view.id()));
        });
        verifyNoInteractions(bed.wallet);
    }

    @Test
    void shippingWaitsForTheAnswerButNotForARejection() {
        ShopOrder order = bed.paidOrder(PaymentMethod.BALANCE);
        AfterSaleView view = requested(order, REFUND_ONLY);
        AfterSaleShippingGuard guard = new AfterSaleShippingGuard(bed.afterSales);

        assertThat(guard.blocksShipping(order.id())).isTrue();
        bed.merchant.reject(SHOPKEEPER, view.id(), "已经打包");
        assertThat(guard.blocksShipping(order.id())).isFalse();
    }

    @Test
    void anotherShopCannotAnswer() {
        ShopOrder order = bed.paidOrder(PaymentMethod.BALANCE);
        AfterSaleView view = requested(order, REFUND_ONLY);
        bed.merchants.withShop(12L, 98L);

        assertThatThrownBy(() -> bed.merchant.approve(98L, view.id()))
                .isInstanceOf(BusinessException.class).hasMessageContaining("售后单不存在");
        assertThatThrownBy(() -> bed.merchant.get(98L, view.id()))
                .isInstanceOf(BusinessException.class).hasMessageContaining("售后单不存在");
        assertThat(bed.merchant.list(98L, null, new PageWindow(0, 20)).content()).isEmpty();
        assertThat(bed.afterSales.findById(view.id()).orElseThrow().status()).isEqualTo(AfterSaleStatus.REQUESTED);
    }

    @Test
    void aClosedShopCannotAnswerAndLeavesItToTheDeadline() {
        AfterSaleTestBed closedShop = new AfterSaleTestBed(MerchantStatus.CLOSED);
        ShopOrder order = closedShop.paidOrder(PaymentMethod.BALANCE);
        AfterSaleView view = closedShop.buyer.request(BUYER, order.id(), REFUND_ONLY, "店都关了");

        assertThatThrownBy(() -> closedShop.merchant.approve(SHOPKEEPER, view.id()))
                .isInstanceOf(BusinessException.class).hasMessageContaining("已关闭");
    }

    @Test
    void aSuspendedShopStillAnswers() {
        AfterSaleTestBed suspended = new AfterSaleTestBed(MerchantStatus.SUSPENDED);
        ShopOrder order = suspended.paidOrder(PaymentMethod.BALANCE);
        AfterSaleView view = suspended.buyer.request(BUYER, order.id(), REFUND_ONLY, "不要了");

        assertThat(suspended.merchant.approve(SHOPKEEPER, view.id()).status()).isEqualTo(AfterSaleStatus.REFUNDED);
    }

    @Test
    void theShopListsWhatAwaitsAnAnswer() {
        ShopOrder first = bed.paidOrder(PaymentMethod.BALANCE);
        ShopOrder second = bed.paidOrder(PaymentMethod.BALANCE);
        AfterSaleView waiting = requested(first, REFUND_ONLY);
        AfterSaleView answered = requested(second, REFUND_ONLY);
        bed.merchant.reject(SHOPKEEPER, answered.id(), "已经打包");

        assertThat(bed.merchant.list(SHOPKEEPER, AfterSaleStatus.REQUESTED, new PageWindow(0, 20)).content())
                .extracting(AfterSaleView::id).containsExactly(waiting.id());
        assertThat(bed.merchant.ofOrder(SHOPKEEPER, second.id())).extracting(AfterSaleView::id)
                .isEqualTo(List.of(answered.id()));
    }

    @Test
    void approvingAnUnshippedMultiSkuOrderRestocksInOneAscendingBatch() {
        long skuA = 7L;
        long skuB = 12L;
        long skuC = 25L;
        bed.stock.setStock(skuA, 5);
        bed.stock.setStock(skuB, null);
        bed.stock.setStock(skuC, 8);
        ShopOrder order = OrderTestFixtures.pendingOrder("202610019901", BUYER, AfterSaleTestBed.MERCHANT,
                List.of(
                        OrderLine.of(103L, skuC, "挂件", "标准款", new BigDecimal("19.90"), 200L, 2),
                        OrderLine.of(104L, null, "已删规格", "旧款", new BigDecimal("9.90"), 100L, 1),
                        OrderLine.of(102L, skuB, "不限量徽章", "标准款", new BigDecimal("12.00"), 100L, 3),
                        OrderLine.of(101L, skuA, "亚克力立牌", "标准款", new BigDecimal("39.90"), 400L, 1)),
                "key-multi-refund", bed.clock.instant());
        order.markPaid(PaymentMethod.BALANCE, bed.clock.instant());
        ShopOrder saved = bed.orders.save(order);
        AfterSaleView view = requested(saved, REFUND_ONLY);

        bed.merchant.approve(SHOPKEEPER, view.id());

        assertThat(bed.stock.restoreBatches()).containsExactly(List.of(
                new StockPort.StockDeduction(skuA, 1),
                new StockPort.StockDeduction(skuB, 3),
                new StockPort.StockDeduction(skuC, 2)));
        assertThat(bed.stock.stockOf(skuA)).isEqualTo(6);
        assertThat(bed.stock.stockOf(skuB)).isNull();
        assertThat(bed.stock.stockOf(skuC)).isEqualTo(10);
    }
}
