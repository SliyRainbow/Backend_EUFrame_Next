package com.eypasoft.euframe.commerce.aftersale.domain;

import com.eypasoft.euframe.commerce.domain.AfterSaleStatus;
import com.eypasoft.euframe.commerce.domain.AfterSaleType;
import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Duration;
import java.time.Instant;

import static com.eypasoft.euframe.commerce.domain.AfterSaleType.REFUND_ONLY;
import static com.eypasoft.euframe.commerce.domain.AfterSaleType.RETURN_AND_REFUND;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AfterSaleTest {

    private static final Instant NOW = Instant.parse("2026-10-01T08:00:00Z");
    private static final ReturnDestination RETURN_TO =
            new ReturnDestination("售后部", "0571-88880000", "浙江省杭州市余杭区文一西路 1 号 3 号仓");

    private static AfterSale requested(AfterSaleType type) {
        return AfterSale.rehydrate(1L, 10L, type, AfterSaleStatus.REQUESTED, "不想要了", null,
                NOW.plus(AfterSale.MERCHANT_ANSWER_WINDOW), null, null, null, null, NOW, null);
    }

    // ------------------------------------------------------------------
    // 申请
    // ------------------------------------------------------------------

    @Test
    void anUnshippedOrderCanOnlyAskForItsMoneyBack() {
        AfterSale sale = AfterSale.request(10L, OrderStatus.PAID, null, REFUND_ONLY, "  拍错了  ", NOW);

        assertThat(sale.status()).isEqualTo(AfterSaleStatus.REQUESTED);
        assertThat(sale.reason()).isEqualTo("拍错了");
        assertThat(sale.dueAt()).isEqualTo(NOW.plus(AfterSale.MERCHANT_ANSWER_WINDOW));
        // 货还没发，谈不上寄回
        assertThatThrownBy(() -> AfterSale.request(10L, OrderStatus.PAID, null, RETURN_AND_REFUND, "拍错了", NOW))
                .isInstanceOf(BusinessException.class).hasMessageContaining("只能申请仅退款");
    }

    @Test
    void aShippedOrderCanAskEitherWay() {
        assertThat(AfterSale.request(10L, OrderStatus.SHIPPED, null, REFUND_ONLY, "快递丢了", NOW).type())
                .isEqualTo(REFUND_ONLY);
        assertThat(AfterSale.request(10L, OrderStatus.SHIPPED, null, RETURN_AND_REFUND, "不合适", NOW).type())
                .isEqualTo(RETURN_AND_REFUND);
    }

    @Test
    void aReceivedOrderCanAskOnlyWithinTheWindowAfterReceipt() {
        Instant received = NOW.minus(AfterSale.AFTER_RECEIPT_WINDOW).plusSeconds(1);
        assertThat(AfterSale.request(10L, OrderStatus.FULFILLED, received, RETURN_AND_REFUND, "坏了", NOW).status())
                .isEqualTo(AfterSaleStatus.REQUESTED);

        Instant longAgo = NOW.minus(AfterSale.AFTER_RECEIPT_WINDOW).minusSeconds(1);
        assertThatThrownBy(() -> AfterSale.request(10L, OrderStatus.FULFILLED, longAgo, REFUND_ONLY, "坏了", NOW))
                .isInstanceOf(BusinessException.class).hasMessageContaining("已超过售后期限");
        // 没有收货时间（早年的旧单）就算不出期限，不放行
        assertThatThrownBy(() -> AfterSale.request(10L, OrderStatus.FULFILLED, null, REFUND_ONLY, "坏了", NOW))
                .isInstanceOf(BusinessException.class).hasMessageContaining("已超过售后期限");
    }

    @ParameterizedTest
    @EnumSource(value = OrderStatus.class, names = {"PENDING_PAYMENT", "CANCELLED", "REFUNDED"})
    void onlyAPaidOrderCanAskForAfterSale(OrderStatus status) {
        assertThatThrownBy(() -> AfterSale.request(10L, status, null, REFUND_ONLY, "退款", NOW))
                .isInstanceOf(BusinessException.class).hasMessageContaining("不能申请售后");
    }

    @Test
    void theReasonIsRequiredAndBounded() {
        assertThatThrownBy(() -> AfterSale.request(10L, OrderStatus.PAID, null, REFUND_ONLY, "  ", NOW))
                .isInstanceOf(BusinessException.class).hasMessageContaining("请写明");
        assertThatThrownBy(() -> AfterSale.request(10L, OrderStatus.PAID, null, REFUND_ONLY,
                "长".repeat(AfterSale.TEXT_MAX_LENGTH + 1), NOW))
                .isInstanceOf(BusinessException.class).hasMessageContaining("最多");
    }

    // ------------------------------------------------------------------
    // 答复与裁定
    // ------------------------------------------------------------------

    @Test
    void approvingARefundGoesStraightToRefunding() {
        AfterSale sale = requested(REFUND_ONLY);

        sale.approve(NOW, RETURN_TO);

        assertThat(sale.status()).isEqualTo(AfterSaleStatus.REFUNDING);
        assertThat(sale.dueAt()).isNull();
    }

    @Test
    void approvingAReturnTellsTheBuyerWhereToSendIt() {
        AfterSale sale = requested(RETURN_AND_REFUND);

        sale.approve(NOW, RETURN_TO);

        assertThat(sale.status()).isEqualTo(AfterSaleStatus.AWAITING_RETURN);
        assertThat(sale.dueAt()).isEqualTo(NOW.plus(AfterSale.RETURN_SHIPPING_WINDOW));
        assertThat(sale.returnDestination()).isEqualTo(RETURN_TO);
    }

    @Test
    void aRefundNeedsNoReturnAddress() {
        AfterSale sale = requested(REFUND_ONLY);

        sale.approve(NOW, RETURN_TO);

        assertThat(sale.returnDestination()).isNull();
    }

    @Test
    void aReturnWithNowhereToSendItIsRefundedStraightAway() {
        // 店铺没有退货地址：逾期视为同意、平台裁定支持，都不能让买家的钱卡在一个没地方寄的退货上
        AfterSale expired = requested(RETURN_AND_REFUND);
        assertThat(expired.expire(expired.dueAt(), null)).isTrue();
        assertThat(expired.status()).isEqualTo(AfterSaleStatus.REFUNDING);
        assertThat(expired.returnDestination()).isNull();

        AfterSale upheld = requested(RETURN_AND_REFUND);
        upheld.reject("不退", NOW);
        upheld.escalate(NOW);
        upheld.uphold(NOW, null);
        assertThat(upheld.status()).isEqualTo(AfterSaleStatus.REFUNDING);
    }

    @Test
    void aRejectionNeedsAReasonAndOpensTheEscalationWindow() {
        AfterSale sale = requested(REFUND_ONLY);
        assertThatThrownBy(() -> sale.reject(" ", NOW)).isInstanceOf(BusinessException.class);

        sale.reject("商品无质量问题", NOW);

        assertThat(sale.status()).isEqualTo(AfterSaleStatus.REJECTED);
        assertThat(sale.resolutionNote()).isEqualTo("商品无质量问题");
        assertThat(sale.dueAt()).isEqualTo(NOW.plus(AfterSale.ESCALATION_WINDOW));
    }

    @Test
    void theBuyerEscalatesOnlyWithinTheWindow() {
        AfterSale sale = requested(REFUND_ONLY);
        sale.reject("商品无质量问题", NOW);
        AfterSale late = AfterSale.rehydrate(2L, 10L, REFUND_ONLY, AfterSaleStatus.REJECTED, "退款", "不退", NOW,
                null, null, null, null, NOW, null);

        sale.escalate(NOW.plus(Duration.ofDays(1)));

        assertThat(sale.status()).isEqualTo(AfterSaleStatus.ESCALATED);
        assertThat(sale.dueAt()).isNull();
        assertThatThrownBy(() -> late.escalate(NOW.plusSeconds(1)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("期限");
    }

    @Test
    void onceEscalatedOnlyThePlatformDecides() {
        AfterSale sale = requested(REFUND_ONLY);
        sale.reject("不退", NOW);
        sale.escalate(NOW);

        // 店主拒绝过了，交给平台之后不能再自己改口
        assertThatThrownBy(() -> sale.approve(NOW, RETURN_TO)).isInstanceOf(BusinessException.class);
        sale.uphold(NOW, RETURN_TO);
        assertThat(sale.status()).isEqualTo(AfterSaleStatus.REFUNDING);
    }

    @Test
    void thePlatformCannotUpholdWhatWasNeverEscalated() {
        assertThatThrownBy(() -> requested(REFUND_ONLY).uphold(NOW, RETURN_TO)).isInstanceOf(BusinessException.class);
    }

    @Test
    void aDenialClosesTheRequestWithTheReason() {
        AfterSale sale = requested(REFUND_ONLY);
        sale.reject("不退", NOW);
        sale.escalate(NOW);
        assertThatThrownBy(() -> sale.deny("", NOW)).isInstanceOf(BusinessException.class);

        sale.deny("买家已签收且无质量问题", NOW);

        assertThat(sale.status()).isEqualTo(AfterSaleStatus.CLOSED);
        assertThat(sale.resolutionNote()).isEqualTo("买家已签收且无质量问题");
        assertThat(sale.closedAt()).isEqualTo(NOW);
        assertThat(sale.dueAt()).isNull();
    }

    // ------------------------------------------------------------------
    // 寄回、退款、撤回
    // ------------------------------------------------------------------

    @Test
    void theReturnIsShippedThenReceivedThenRefunded() {
        AfterSale sale = requested(RETURN_AND_REFUND);
        sale.approve(NOW, RETURN_TO);
        assertThatThrownBy(() -> sale.shipReturn("顺丰速运", " ", NOW)).isInstanceOf(BusinessException.class);

        sale.shipReturn(" 顺丰速运 ", "SF2002", NOW);
        assertThat(sale.status()).isEqualTo(AfterSaleStatus.RETURN_SHIPPED);
        assertThat(sale.returnCarrier()).isEqualTo("顺丰速运");
        assertThat(sale.returnShippedAt()).isEqualTo(NOW);
        assertThat(sale.dueAt()).isEqualTo(NOW.plus(AfterSale.RETURN_RECEIPT_WINDOW));

        sale.receiveReturn();
        assertThat(sale.status()).isEqualTo(AfterSaleStatus.REFUNDING);

        sale.refunded(NOW);
        assertThat(sale.status()).isEqualTo(AfterSaleStatus.REFUNDED);
        assertThat(sale.closedAt()).isEqualTo(NOW);
        assertThat(sale.isOpen()).isFalse();
    }

    @Test
    void theBuyerCanWithdrawUntilTheGoodsOrTheMoneyAreOnTheirWay() {
        AfterSale requested = requested(RETURN_AND_REFUND);
        requested.withdraw(NOW);
        assertThat(requested.status()).isEqualTo(AfterSaleStatus.WITHDRAWN);
        assertThat(requested.closedAt()).isEqualTo(NOW);

        AfterSale shipped = requested(RETURN_AND_REFUND);
        shipped.approve(NOW, RETURN_TO);
        shipped.shipReturn("顺丰速运", "SF2002", NOW);
        assertThatThrownBy(() -> shipped.withdraw(NOW)).isInstanceOf(BusinessException.class);

        AfterSale refunding = requested(REFUND_ONLY);
        refunding.approve(NOW, RETURN_TO);
        assertThatThrownBy(() -> refunding.withdraw(NOW)).isInstanceOf(BusinessException.class);
    }

    // ------------------------------------------------------------------
    // 到期推进
    // ------------------------------------------------------------------

    @Test
    void nothingMovesBeforeItsDeadline() {
        AfterSale sale = requested(REFUND_ONLY);

        assertThat(sale.expire(sale.dueAt().minusSeconds(1), RETURN_TO)).isFalse();
        assertThat(sale.status()).isEqualTo(AfterSaleStatus.REQUESTED);
    }

    @Test
    void aShopThatNeverAnswersIsTakenAsAgreeing() {
        AfterSale sale = requested(REFUND_ONLY);

        assertThat(sale.expire(sale.dueAt(), RETURN_TO)).isTrue();
        assertThat(sale.status()).isEqualTo(AfterSaleStatus.REFUNDING);
    }

    @Test
    void aRejectionNobodyEscalatesCloses() {
        AfterSale sale = requested(REFUND_ONLY);
        sale.reject("不退", NOW);

        assertThat(sale.expire(sale.dueAt(), RETURN_TO)).isTrue();
        assertThat(sale.status()).isEqualTo(AfterSaleStatus.CLOSED);
        assertThat(sale.resolutionNote()).isEqualTo("不退");
    }

    @Test
    void goodsNeverSentBackCloseTheRequest() {
        AfterSale sale = requested(RETURN_AND_REFUND);
        sale.approve(NOW, RETURN_TO);

        assertThat(sale.expire(sale.dueAt(), RETURN_TO)).isTrue();
        assertThat(sale.status()).isEqualTo(AfterSaleStatus.CLOSED);
        assertThat(sale.resolutionNote()).contains("未在期限内寄回");
    }

    @Test
    void aReturnTheShopNeverConfirmsIsTakenAsReceived() {
        AfterSale sale = requested(RETURN_AND_REFUND);
        sale.approve(NOW, RETURN_TO);
        sale.shipReturn("顺丰速运", "SF2002", NOW);

        assertThat(sale.expire(sale.dueAt(), RETURN_TO)).isTrue();
        assertThat(sale.status()).isEqualTo(AfterSaleStatus.REFUNDING);
    }

    @Test
    void theRefundItselfHasNoDeadline() {
        AfterSale sale = requested(REFUND_ONLY);
        sale.approve(NOW, RETURN_TO);

        assertThat(sale.expire(NOW.plus(Duration.ofDays(365)), RETURN_TO)).isFalse();
        assertThat(sale.status()).isEqualTo(AfterSaleStatus.REFUNDING);
    }

    // ------------------------------------------------------------------
    // 发货
    // ------------------------------------------------------------------

    @Test
    void shippingWaitsUntilTheShopHasAnswered() {
        AfterSale sale = requested(REFUND_ONLY);
        assertThat(sale.holdsShipment()).isTrue();

        // 店主拒绝就是要发货：买家仍可申请介入，平台裁定时看得到货已发出
        sale.reject("已备货，正常发出", NOW);
        assertThat(sale.holdsShipment()).isFalse();

        sale.escalate(NOW);
        assertThat(sale.holdsShipment()).isTrue();
        sale.uphold(NOW, RETURN_TO);
        assertThat(sale.holdsShipment()).isTrue();
        sale.refunded(NOW);
        assertThat(sale.holdsShipment()).isFalse();
    }
}
