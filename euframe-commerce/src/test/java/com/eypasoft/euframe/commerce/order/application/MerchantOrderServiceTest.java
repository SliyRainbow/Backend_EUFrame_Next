package com.eypasoft.euframe.commerce.order.application;

import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.domain.PaymentMethod;
import com.eypasoft.euframe.commerce.merchant.application.MerchantStorageStub;
import com.eypasoft.euframe.commerce.merchant.application.MerchantWorkspaceService;
import com.eypasoft.euframe.commerce.order.domain.OrderLine;
import com.eypasoft.euframe.commerce.order.domain.OrderTestFixtures;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MerchantOrderServiceTest {

    private static final long MERCHANT = 11L;
    private static final long OTHER_MERCHANT = 12L;
    private static final long SHOPKEEPER = 31L;
    private static final long BUYER = 21L;
    private static final long OUTSIDER = 99L;
    private static final Instant NOW = Instant.parse("2026-09-22T08:00:00Z");
    private static final PageWindow FIRST_PAGE = new PageWindow(0, 20);

    private InMemoryOrders orders;
    private IdentityAccountDirectory accounts;
    private MerchantOrderService service;

    @BeforeEach
    void setUp() {
        orders = new InMemoryOrders(Clock.fixed(NOW, ZoneOffset.UTC));
        accounts = mock(IdentityAccountDirectory.class);
        when(accounts.findByIds(any())).thenReturn(Map.of(BUYER,
                new IdentityAccountView(BUYER, "ayaya", "阿绫", "/api/content/media-assets/88/content",
                        null, "USER", 1, 1L, 1)));
        MerchantStorageStub merchants = new MerchantStorageStub(MERCHANT, SHOPKEEPER);
        service = new MerchantOrderService(orders,
                new MerchantWorkspaceService(merchants, merchants.directory()), merchants.directory(), accounts);
    }

    private static OrderLine line() {
        return OrderLine.of(100L, 1L, "亚克力立牌", "标准款", new BigDecimal("39.90"), null, 1);
    }

    private ShopOrder order(String orderNo, long merchantId, String key) {
        return orders.save(OrderTestFixtures.pendingOrder(orderNo, BUYER, merchantId, List.of(line()), key, NOW));
    }

    // ------------------------------------------------------------------
    // 列表与归属
    // ------------------------------------------------------------------

    @Test
    void listOnlyReturnsMyShopsOrdersNewestFirst() {
        ShopOrder mineOld = order("202609220001", MERCHANT, "key-1");
        ShopOrder mineNew = order("202609220002", MERCHANT, "key-2");
        order("202609220003", OTHER_MERCHANT, "key-3");

        PageResult<MerchantOrderService.MerchantOrderView> page = service.list(SHOPKEEPER, null, FIRST_PAGE);

        assertThat(page.content()).extracting(view -> view.order().id())
                .containsExactly(mineNew.id(), mineOld.id());
    }

    @Test
    void listCanBeFilteredByStatus() {
        ShopOrder pending = order("202609220001", MERCHANT, "key-1");
        ShopOrder paid = order("202609220002", MERCHANT, "key-2");
        markPaid(paid);

        assertThat(service.list(SHOPKEEPER, OrderStatus.PAID, FIRST_PAGE).content())
                .extracting(view -> view.order().id()).containsExactly(paid.id());
        assertThat(service.list(SHOPKEEPER, OrderStatus.PENDING_PAYMENT, FIRST_PAGE).content())
                .extracting(view -> view.order().id()).containsExactly(pending.id());
    }

    @Test
    void theBuyerNameIsResolvedForTheShopkeeper() {
        order("202609220001", MERCHANT, "key-1");

        assertThat(service.list(SHOPKEEPER, null, FIRST_PAGE).content())
                .singleElement()
                .satisfies(view -> {
                    assertThat(view.buyerName()).isEqualTo("阿绫");
                    assertThat(view.buyerAvatarUrl()).isEqualTo("/api/content/media-assets/88/content");
                });
    }

    @Test
    void aDeletedBuyerLeavesTheNameNullInsteadOfBreakingThePage() {
        // 一个买家账号消失不该让整页订单 500
        when(accounts.findByIds(any())).thenReturn(Map.of());
        order("202609220001", MERCHANT, "key-1");

        assertThat(service.list(SHOPKEEPER, null, FIRST_PAGE).content())
                .singleElement()
                .satisfies(view -> {
                    assertThat(view.buyerName()).isNull();
                    assertThat(view.buyerAvatarUrl()).isNull();
                });
    }

    @Test
    void someoneWhoIsNotAMerchantSeesNoOrderList() {
        order("202609220001", MERCHANT, "key-1");

        assertThatThrownBy(() -> service.list(OUTSIDER, null, FIRST_PAGE))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("还没有开店");
    }

    // ------------------------------------------------------------------
    // 详情
    // ------------------------------------------------------------------

    @Test
    void detailCarriesTheAuditTrail() {
        ShopOrder mine = order("202609220001", MERCHANT, "key-1");
        orders.appendEvent(mine.id(), null, OrderStatus.PENDING_PAYMENT,
                com.eypasoft.euframe.commerce.order.domain.OrderActor.BUYER, BUYER, null);

        MerchantOrderService.MerchantOrderDetail detail = service.get(SHOPKEEPER, mine.id());

        assertThat(detail.order().order().orderNo()).isEqualTo("202609220001");
        assertThat(detail.events()).hasSize(1);
        // 收货信息要能看到，否则商户不知道往哪发
        assertThat(detail.order().order().shipment().receiverName())
                .isEqualTo(OrderTestFixtures.consignee().name());
    }

    @Test
    void anotherShopsOrderIsNotFoundRatherThanForbidden() {
        ShopOrder notMine = order("202609220003", OTHER_MERCHANT, "key-3");

        assertThatThrownBy(() -> service.get(SHOPKEEPER, notMine.id()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("订单不存在");
    }

    // ------------------------------------------------------------------
    // 工作台待办计数
    // ------------------------------------------------------------------

    @Test
    void theSummaryCoversEveryStatusEvenTheEmptyOnes() {
        markPaid(order("202609220002", MERCHANT, "key-2"));
        order("202609220001", MERCHANT, "key-1");
        order("202609220003", OTHER_MERCHANT, "key-3");

        Map<OrderStatus, Long> counts = service.countByStatus(SHOPKEEPER);

        // 前端拿到的永远是完整的键集，不必为「这个状态没有订单」写判空
        assertThat(counts.keySet()).containsExactlyInAnyOrder(OrderStatus.values());
        assertThat(counts.get(OrderStatus.PENDING_PAYMENT)).isEqualTo(1L);
        assertThat(counts.get(OrderStatus.PAID)).isEqualTo(1L);
        assertThat(counts.get(OrderStatus.SHIPPED)).isZero();
        // 别家店的订单不计入
        assertThat(counts.values().stream().mapToLong(Long::longValue).sum()).isEqualTo(2L);
    }

    private void markPaid(ShopOrder order) {
        order.markPaid(PaymentMethod.CASH, NOW);
        orders.save(order);
    }
}
