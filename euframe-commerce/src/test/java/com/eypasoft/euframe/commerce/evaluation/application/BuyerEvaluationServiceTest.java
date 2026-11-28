package com.eypasoft.euframe.commerce.evaluation.application;

import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.domain.PaymentMethod;
import com.eypasoft.euframe.commerce.evaluation.domain.ProductEvaluation;
import com.eypasoft.euframe.commerce.order.application.InMemoryOrders;
import com.eypasoft.euframe.commerce.order.domain.OrderCharges;
import com.eypasoft.euframe.commerce.order.domain.OrderLine;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.commerce.product.application.InMemoryProducts;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.moderation.application.port.in.UserSanctionQuery;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 买家写评价的闸门。
 *
 * <p>重点是「只有买过的人才能评」：订单要是本人的、要已完成、行要属于这张订单，
 * 商品 id 与作者都从订单里取——请求体里根本没有这两个字段可供伪造。</p>
 */
class BuyerEvaluationServiceTest {

    private static final long BUYER = 21L;
    private static final long STRANGER = 22L;
    private static final long MERCHANT = 11L;
    private static final long PRODUCT = 301L;
    private static final Instant NOW = Instant.parse("2026-09-24T08:00:00Z");

    private InMemoryOrders orders;
    private InMemoryEvaluations evaluations;
    private UserSanctionQuery sanctions;
    private BuyerEvaluationService service;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        orders = new InMemoryOrders(clock);
        evaluations = new InMemoryEvaluations(new InMemoryProducts());
        sanctions = mock(UserSanctionQuery.class);
        when(sanctions.findActiveMute(BUYER)).thenReturn(Optional.empty());
        service = new BuyerEvaluationService(evaluations, orders, sanctions, clock);
    }

    private ShopOrder order(OrderStatus status, Long productId) {
        OrderLine line = OrderLine.of(productId, 401L, "亚克力立牌", "云宝黛西款",
                new BigDecimal("39.00"), null, 1);
        ShopOrder created = ShopOrder.rehydrate(1L, "EU2026092400001", BUYER, MERCHANT, null,
                List.of(line), status, PaymentMethod.CASH, status == OrderStatus.PENDING_PAYMENT ? (Instant) null : NOW,
                null, null, NOW, null, null, OrderCharges.NONE);
        return orders.save(created);
    }

    private static BuyerEvaluationService.EvaluationDraft draft(int score) {
        return new BuyerEvaluationService.EvaluationDraft(score, "做工很好", List.of(), false);
    }

    @Test
    void takesTheProductAndTheAuthorFromTheOrderNotFromTheRequest() {
        ShopOrder order = order(OrderStatus.FULFILLED, PRODUCT);
        long lineId = order.lines().getFirst().id();

        ProductEvaluation saved = service.submit(BUYER, order.id(), lineId, draft(5));

        assertThat(saved.productId()).isEqualTo(PRODUCT);
        assertThat(saved.authorUserId()).isEqualTo(BUYER);
        assertThat(saved.orderLineId()).isEqualTo(lineId);
        assertThat(saved.createdAt()).isEqualTo(NOW);
    }

    @Test
    void treatsSomeoneElsesOrderAsNonexistent() {
        ShopOrder order = order(OrderStatus.FULFILLED, PRODUCT);
        when(sanctions.findActiveMute(STRANGER)).thenReturn(Optional.empty());

        // 404 而不是 403：403 等于确认"这张订单存在"
        assertThatThrownBy(() -> service.submit(STRANGER, order.id(), order.lines().getFirst().id(), draft(5)))
                .isInstanceOf(BusinessException.class)
                .extracting(error -> ((BusinessException) error).getStatus())
                .isEqualTo(404);
    }

    @Test
    void waitsUntilTheOrderIsFulfilled() {
        for (OrderStatus notYet : List.of(OrderStatus.PENDING_PAYMENT, OrderStatus.PAID, OrderStatus.SHIPPED)) {
            ShopOrder order = order(notYet, PRODUCT);

            // 实物要确认收货后才能评——货还没到手的评价说明不了东西好不好
            assertThatThrownBy(() -> service.submit(BUYER, order.id(), order.lines().getFirst().id(), draft(5)))
                    .as(notYet.name())
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("订单完成后才能评价");
        }
    }

    @Test
    void refusesALineThatIsNotInThisOrder() {
        ShopOrder order = order(OrderStatus.FULFILLED, PRODUCT);

        assertThatThrownBy(() -> service.submit(BUYER, order.id(), 9_999L, draft(5)))
                .isInstanceOf(BusinessException.class)
                .extracting(error -> ((BusinessException) error).getStatus())
                .isEqualTo(404);
    }

    @Test
    void cannotEvaluateAProductThatHasBeenDeleted() {
        // 商品被删后订单行的 product_id 已被置空，评价无处可挂
        ShopOrder order = order(OrderStatus.FULFILLED, null);

        assertThatThrownBy(() -> service.submit(BUYER, order.id(), order.lines().getFirst().id(), draft(5)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("商品已被删除");
    }

    @Test
    void evaluatesEachPurchaseOnlyOnce() {
        ShopOrder order = order(OrderStatus.FULFILLED, PRODUCT);
        long lineId = order.lines().getFirst().id();
        service.submit(BUYER, order.id(), lineId, draft(5));

        assertThatThrownBy(() -> service.submit(BUYER, order.id(), lineId, draft(1)))
                .isInstanceOf(BusinessException.class)
                .extracting(error -> ((BusinessException) error).getStatus())
                .isEqualTo(409);
    }

    @Test
    void mutedBuyersCannotEvaluate() {
        ShopOrder order = order(OrderStatus.FULFILLED, PRODUCT);
        when(sanctions.findActiveMute(BUYER))
                .thenReturn(Optional.of(new UserSanctionQuery.ActiveMute(NOW.plusSeconds(3600), "刷屏")));

        // 评价是公开发言，与发帖、评论过同一道禁言闸
        assertThatThrownBy(() -> service.submit(BUYER, order.id(), order.lines().getFirst().id(), draft(5)))
                .isInstanceOf(BusinessException.class)
                .extracting(error -> ((BusinessException) error).getStatus())
                .isEqualTo(403);
    }

    @Test
    void listsOnlyTheEvaluationsOnTheBuyersOwnOrder() {
        ShopOrder order = order(OrderStatus.FULFILLED, PRODUCT);
        service.submit(BUYER, order.id(), order.lines().getFirst().id(), draft(4));

        assertThat(service.findForOrder(BUYER, order.id())).hasSize(1);
        assertThatThrownBy(() -> service.findForOrder(STRANGER, order.id()))
                .isInstanceOf(BusinessException.class);
    }
}
