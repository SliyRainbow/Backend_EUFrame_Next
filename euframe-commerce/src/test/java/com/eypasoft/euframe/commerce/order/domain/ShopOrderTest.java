package com.eypasoft.euframe.commerce.order.domain;

import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.domain.PaymentMethod;
import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ShopOrderTest {

    private static final Instant NOW = Instant.parse("2026-09-20T08:00:00Z");

    private static OrderLine line(long skuId, String cash, Long points, int quantity) {
        return OrderLine.of(100L + skuId, skuId, "商品" + skuId, "规格" + skuId,
                cash == null ? null : new BigDecimal(cash), points, quantity);
    }

    private static ShopOrder pending(OrderLine... lines) {
        return OrderTestFixtures.pendingOrder("202609200001", 21L, 11L, List.of(lines), "key-1", NOW);
    }

    /** 已发货的订单，供确认收货相关用例使用。 */
    private static ShopOrder shipped() {
        ShopOrder order = pending(line(1L, "39.90", null, 1));
        order.markPaid(PaymentMethod.CASH, NOW);
        order.ship("顺丰速运", "SF1234567890", null, NOW);
        return order;
    }

    // ------------------------------------------------------------------
    // 开单与总额
    // ------------------------------------------------------------------

    @Test
    void totalsAreTheSumOfTheLinesInBothCurrencies() {
        ShopOrder order = pending(
                line(1L, "39.90", null, 2),
                line(2L, null, 500L, 1));

        assertThat(order.totalAmount()).isEqualByComparingTo("79.80");
        assertThat(order.totalPoints()).isEqualTo(500L);
        assertThat(order.status()).isEqualTo(OrderStatus.PENDING_PAYMENT);
        assertThat(order.paymentMethod()).isNull();
        assertThat(order.id()).isEqualTo(ShopOrder.UNSAVED_ID);
    }

    @Test
    void anOrderWithoutLinesCannotExist() {
        assertThatThrownBy(() -> ShopOrder.create("202609200001", 21L, 11L, List.of(), null, NOW,
                OrderShipment.of(OrderTestFixtures.consignee()), OrderCharges.NONE))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void anOrderCannotBeCreatedWithoutAConsignee() {
        // 没有收货人的订单开出来就是一张永远发不出去的单
        assertThatThrownBy(() -> ShopOrder.create("202609200001", 21L, 11L,
                List.of(line(1L, "39.90", null, 1)), "key-1", NOW, null, OrderCharges.NONE))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("收货地址");
    }

    // ------------------------------------------------------------------
    // 运费与满减
    // ------------------------------------------------------------------

    private static ShopOrder pendingWith(OrderCharges charges, OrderLine... lines) {
        return ShopOrder.create("202609200001", 21L, 11L, List.of(lines), "key-1", NOW,
                OrderShipment.of(OrderTestFixtures.consignee()), charges);
    }

    @Test
    void shippingIsAddedAndTheDiscountTakenOffOnlyTheCashTotal() {
        ShopOrder order = pendingWith(new OrderCharges(new BigDecimal("8"), 80L, new BigDecimal("10")),
                line(1L, "39.90", 400L, 3));

        // 现金：119.70 − 10 + 8；积分：1200 + 80，满减不碰积分
        assertThat(order.totalAmount()).isEqualByComparingTo("117.70");
        assertThat(order.totalPoints()).isEqualTo(1280L);
        assertThat(order.discountAmount()).isEqualByComparingTo("10.00");
        assertThat(order.shippingAmount()).isEqualByComparingTo("8.00");
        assertThat(order.shippingPoints()).isEqualTo(80L);
    }

    @Test
    void chargesMustMatchHowTheOrderCanBePaid() {
        // 积分专享的单收不了现金运费，也没有现金可减
        assertThatThrownBy(() -> pendingWith(new OrderCharges(new BigDecimal("8"), 0L, BigDecimal.ZERO),
                line(1L, null, 500L, 1))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> pendingWith(new OrderCharges(BigDecimal.ZERO, 0L, new BigDecimal("5")),
                line(1L, null, 500L, 1))).isInstanceOf(IllegalArgumentException.class);
        // 有一行只收现金，这张单就付不了积分，也就没有积分运费
        assertThatThrownBy(() -> pendingWith(new OrderCharges(BigDecimal.ZERO, 80L, BigDecimal.ZERO),
                line(1L, "39.90", 400L, 1), line(2L, "9.90", null, 1))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aDiscountNeverTakesTheGoodsDownToNothing() {
        assertThatThrownBy(() -> pendingWith(new OrderCharges(BigDecimal.ZERO, 0L, new BigDecimal("39.90")),
                line(1L, "39.90", null, 1))).isInstanceOf(IllegalArgumentException.class);
        // 金额只到分：多出来的小数位不悄悄舍掉
        assertThatThrownBy(() -> new OrderCharges(BigDecimal.ZERO, 0L, new BigDecimal("0.005")))
                .isInstanceOf(ArithmeticException.class);
        assertThatThrownBy(() -> new OrderCharges(new BigDecimal("-1"), 0L, BigDecimal.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aLineMustHaveAtLeastOnePrice() {
        // 白给的订单行会让「这件商品卖了什么价」无从对账
        assertThatThrownBy(() -> line(1L, null, null, 1))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("至少要有一种价格");
    }

    @Test
    void aLinePriceMustBePositive() {
        // 0 元的行付不了款：现金通道不收 0 元单
        assertThatThrownBy(() -> line(1L, "0.00", null, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> line(1L, null, 0L, 1)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aLineBuysAtMost999OfTheSameSku() {
        assertThat(line(1L, "1.00", null, OrderLine.MAX_QUANTITY).quantity()).isEqualTo(999);
        assertThatThrownBy(() -> line(1L, "1.00", null, OrderLine.MAX_QUANTITY + 1))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("最多购买 999 件");
        assertThatThrownBy(() -> line(1L, "1.00", null, 0))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("必须为正");
    }

    @Test
    void pointTotalsFailInsteadOfWrappingAroundOnOverflow() {
        // 普通乘法在溢出时绕回一个很小的数——那就是用几个积分买走整单。精确乘法直接失败。
        OrderLine huge = new OrderLine(1L, 1L, 1L, "商品", "规格", null, Long.MAX_VALUE / 2, 3);
        assertThatThrownBy(huge::lineTotalPoints).isInstanceOf(ArithmeticException.class);

        OrderLine half = new OrderLine(2L, 2L, 2L, "商品", "规格", null, Long.MAX_VALUE / 2 + 1, 1);
        assertThatThrownBy(() -> pending(half, new OrderLine(3L, 3L, 3L, "商品", "规格", null, Long.MAX_VALUE / 2 + 1, 1)))
                .isInstanceOf(ArithmeticException.class);
    }

    // ------------------------------------------------------------------
    // 付款
    // ------------------------------------------------------------------

    @Test
    void payingStampsTheTimestampAndTheMethod() {
        ShopOrder order = pending(line(1L, "39.90", null, 1));

        order.markPaid(PaymentMethod.BALANCE, NOW);

        assertThat(order.status()).isEqualTo(OrderStatus.PAID);
        assertThat(order.paidAt()).isEqualTo(NOW);
        // 退款按它原路退回
        assertThat(order.paymentMethod()).isEqualTo(PaymentMethod.BALANCE);
    }

    @Test
    void theMethodMustMatchHowTheLinesArePriced() {
        ShopOrder cashOnly = pending(line(1L, "39.90", null, 1));
        assertThatThrownBy(() -> cashOnly.requirePayableBy(PaymentMethod.POINTS))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不支持积分支付");

        ShopOrder mixed = pending(line(1L, "39.90", null, 1), line(2L, null, 500L, 1));
        // 混着「只能现金」与「只能积分」的行，哪种方式都结不了
        assertThatThrownBy(() -> mixed.requirePayableBy(PaymentMethod.POINTS)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> mixed.requirePayableBy(PaymentMethod.CASH))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不支持现金支付");
        assertThatThrownBy(() -> mixed.markPaid(PaymentMethod.BALANCE, NOW)).isInstanceOf(BusinessException.class);
        assertThat(mixed.status()).isEqualTo(OrderStatus.PENDING_PAYMENT);
    }

    @Test
    void payingTwiceOrAfterCancellationIsRejected() {
        ShopOrder paid = pending(line(1L, "39.90", null, 1));
        paid.markPaid(PaymentMethod.CASH, NOW);
        assertThatThrownBy(() -> paid.markPaid(PaymentMethod.BALANCE, NOW))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不能支付");
        // 第二次失败不会改掉第一次记下的付款方式
        assertThat(paid.paymentMethod()).isEqualTo(PaymentMethod.CASH);

        ShopOrder cancelled = pending(line(1L, "39.90", null, 1));
        cancelled.cancel("买家主动取消", NOW);
        assertThatThrownBy(() -> cancelled.markPaid(PaymentMethod.CASH, NOW))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不能支付");
    }

    // ------------------------------------------------------------------
    // 取消
    // ------------------------------------------------------------------

    @Test
    void cancellingRequiresAReasonAndStampsIt() {
        ShopOrder order = pending(line(1L, "39.90", null, 1));

        order.cancel("买家主动取消", NOW);

        assertThat(order.status()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(order.cancelReason()).isEqualTo("买家主动取消");
        assertThat(order.cancelledAt()).isEqualTo(NOW);
    }

    @Test
    void aPaidOrderCannotBeCancelled() {
        // 钱已入账的订单不能直接作废：退款是另一条需要商户/平台参与的路径
        ShopOrder order = pending(line(1L, "39.90", null, 1));
        order.markPaid(PaymentMethod.CASH, NOW);

        assertThatThrownBy(() -> order.cancel("反悔", NOW))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不能取消");
    }

    @Test
    void cancellingWithoutAReasonIsRejected() {
        ShopOrder order = pending(line(1L, "39.90", null, 1));

        assertThatThrownBy(() -> order.cancel("  ", NOW))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("理由");
    }

    // ------------------------------------------------------------------
    // 发货与确认收货
    // ------------------------------------------------------------------

    @Test
    void shippingStampsCarrierTrackingAndTime() {
        ShopOrder order = pending(line(1L, "39.90", null, 1));
        order.markPaid(PaymentMethod.CASH, NOW);

        order.ship("顺丰速运", "SF1234567890", "已附赠品", NOW);

        assertThat(order.status()).isEqualTo(OrderStatus.SHIPPED);
        assertThat(order.shipment().carrier()).isEqualTo("顺丰速运");
        assertThat(order.shipment().trackingNo()).isEqualTo("SF1234567890");
        assertThat(order.shipment().merchantNote()).isEqualTo("已附赠品");
        assertThat(order.shipment().shippedAt()).isEqualTo(NOW);
    }

    @Test
    void shippingBeforePaymentIsRejected() {
        ShopOrder order = pending(line(1L, "39.90", null, 1));

        assertThatThrownBy(() -> order.ship("顺丰速运", "SF1", null, NOW))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不能发货");
    }

    @Test
    void shippingTwiceIsRejected() {
        ShopOrder order = shipped();

        assertThatThrownBy(() -> order.ship("顺丰速运", "SF2", null, NOW))
                .isInstanceOf(BusinessException.class)
                // 第二次已不在 PAID，状态机先拦下来
                .hasMessageContaining("不能发货");
    }

    @Test
    void shippingNeedsBothCarrierAndTrackingNumber() {
        // 只给单号不说哪家快递，买家拿着号也不知道去哪查
        ShopOrder missingCarrier = pending(line(1L, "39.90", null, 1));
        missingCarrier.markPaid(PaymentMethod.CASH, NOW);
        assertThatThrownBy(() -> missingCarrier.ship("  ", "SF1", null, NOW))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("承运商");

        ShopOrder missingTracking = pending(line(1L, "39.90", null, 1));
        missingTracking.markPaid(PaymentMethod.CASH, NOW);
        assertThatThrownBy(() -> missingTracking.ship("顺丰速运", "", null, NOW))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("运单号");
    }

    @Test
    void confirmingReceiptCompletesTheOrder() {
        ShopOrder order = shipped();
        Instant later = NOW.plusSeconds(86_400);

        order.confirmReceipt(later);

        assertThat(order.status()).isEqualTo(OrderStatus.FULFILLED);
        assertThat(order.shipment().confirmedAt()).isEqualTo(later);
    }

    @Test
    void confirmingReceiptBeforeShippingIsRejected() {
        ShopOrder order = pending(line(1L, "39.90", null, 1));
        order.markPaid(PaymentMethod.CASH, NOW);

        assertThatThrownBy(() -> order.confirmReceipt(NOW))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不能确认收货");
    }

    @Test
    void onlyAFulfilledOrderIsSettledAndOnlyOnce() {
        ShopOrder notReceived = shipped();
        assertThatThrownBy(() -> notReceived.markSettled(NOW)).isInstanceOf(BusinessException.class);

        ShopOrder received = shipped();
        received.confirmReceipt(NOW);
        received.markSettled(NOW);

        assertThat(received.settledAt()).isEqualTo(NOW);
        assertThat(received.status()).isEqualTo(OrderStatus.FULFILLED);
        assertThatThrownBy(() -> received.markSettled(NOW)).isInstanceOf(BusinessException.class)
                .hasMessageContaining("已经结算");
        // 结算过的钱已经给了店铺：不能再退给买家
        assertThatThrownBy(received::markRefunded).isInstanceOf(BusinessException.class)
                .hasMessageContaining("已经结算");
    }

    @Test
    void anExternallySettledOrderCannotCreditTheMerchantAgain() {
        ShopOrder order = ShopOrder.rehydrate(7L, "recorded-order", 21L, 11L, "recorded-key",
                List.of(line(1L, "39.90", null, 1)), OrderStatus.FULFILLED, PaymentMethod.CASH,
                NOW, null, null, NOW, null, null, OrderCharges.NONE, false);

        assertThat(order.automaticSettlement()).isFalse();
        assertThatThrownBy(() -> order.markSettled(NOW)).isInstanceOf(BusinessException.class);
        assertThat(order.settledAt()).isNull();
    }

    @Test
    void aLegacyOrderWithoutShipmentIsRejectedAtShipTimeNotAtLoadTime() {
        // V57 之前建立的订单没有发货记录。读得出来（否则历史订单页直接 500），
        // 但发货时必须被明确拒绝，而不是空指针。
        ShopOrder legacy = ShopOrder.rehydrate(7L, "202609200001", 21L, 11L, "key-1",
                List.of(line(1L, "39.90", null, 1)),
                OrderStatus.PAID, PaymentMethod.CASH, NOW, null, null, NOW, null, null, OrderCharges.NONE);

        assertThat(legacy.shipment()).isNull();
        assertThatThrownBy(() -> legacy.ship("顺丰速运", "SF1", null, NOW))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("缺少收货信息");
    }
}
