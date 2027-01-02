package com.eypasoft.euframe.commerce.order.application;

import com.eypasoft.euframe.commerce.application.port.in.OrderView;
import com.eypasoft.euframe.commerce.merchant.application.MerchantSummary;
import com.eypasoft.euframe.commerce.order.domain.OrderLine;
import com.eypasoft.euframe.commerce.order.domain.OrderTestFixtures;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.user.api.IdentityAccountDirectory;
import com.eypasoft.euframe.user.api.IdentityAccountView;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 订单视图的店铺名片。
 *
 * <p>买家、商户后台、平台后台与下单 / 支付 / 发货的返回值都经这一个转换出视图，
 * 钉住它就钉住了「每张订单都带店铺名与头像」；店铺查不到时两者一起留空，由展示层兜底。</p>
 */
class OrderViewsTest {

    private static final Instant NOW = Instant.parse("2026-09-24T08:00:00Z");

    private static ShopOrder order() {
        return order("EU20260924000001", 21L, "key-1");
    }

    private static ShopOrder order(String orderNo, long buyerUserId, String key) {
        OrderLine line = OrderLine.of(100L, 1L, "亚克力立牌", "标准款", new BigDecimal("39.90"), null, 1);
        return OrderTestFixtures.pendingOrder(orderNo, buyerUserId, 11L, List.of(line), key, NOW);
    }

    private static IdentityAccountView buyer(long id, String displayName, String avatar) {
        return new IdentityAccountView(id, "user-" + id, displayName, avatar, null, "USER", 1, 1L, 1);
    }

    @Test
    void anOrderCarriesItsShopsNameAndAvatar() {
        OrderView view = OrderViews.of(order(), new MerchantSummary(11L, "夜流的小铺", "https://cdn.example.com/shop.png", true));

        assertThat(view.merchantName()).isEqualTo("夜流的小铺");
        assertThat(view.merchantAvatarUrl()).isEqualTo("https://cdn.example.com/shop.png");
    }

    @Test
    void anOrderOfAVanishedShopLeavesBothBlank() {
        OrderView view = OrderViews.of(order(), null);

        assertThat(view.merchantName()).isNull();
        assertThat(view.merchantAvatarUrl()).isNull();
    }

    @Test
    void resolveBuyersSkipsDirectoryLookupWhenOrderListIsEmpty() {
        IdentityAccountDirectory accounts = mock(IdentityAccountDirectory.class);

        assertThat(OrderViews.resolveBuyers(List.of(), accounts)).isEmpty();
        verify(accounts, never()).findByIds(any());
    }

    @Test
    void resolveBuyersDeduplicatesBuyerIdsBeforeQueryingDirectory() {
        IdentityAccountDirectory accounts = mock(IdentityAccountDirectory.class);
        IdentityAccountView buyer21 = buyer(21L, "阿绫", "/api/v1/media/88/content");
        IdentityAccountView buyer22 = buyer(22L, "小皮", "/api/v1/media/99/content");
        when(accounts.findByIds(List.of(21L, 22L))).thenReturn(Map.of(21L, buyer21, 22L, buyer22));

        Map<Long, IdentityAccountView> resolved = OrderViews.resolveBuyers(
                List.of(
                        order("EU20260924000001", 21L, "key-1"),
                        order("EU20260924000002", 21L, "key-2"),
                        order("EU20260924000003", 22L, "key-3")),
                accounts);

        assertThat(resolved).containsExactlyInAnyOrderEntriesOf(Map.of(21L, buyer21, 22L, buyer22));
        verify(accounts).findByIds(List.of(21L, 22L));
    }

    @Test
    void buyerDisplayNameAndAvatarUrlNormalizeNullAndBlankValues() {
        assertThat(OrderViews.buyerDisplayName(null)).isNull();
        assertThat(OrderViews.buyerDisplayName(buyer(21L, "阿绫", null))).isEqualTo("阿绫");

        assertThat(OrderViews.buyerAvatarUrl(null)).isNull();
        assertThat(OrderViews.buyerAvatarUrl(buyer(21L, "阿绫", null))).isNull();
        assertThat(OrderViews.buyerAvatarUrl(buyer(21L, "阿绫", "   "))).isNull();
        assertThat(OrderViews.buyerAvatarUrl(buyer(21L, "阿绫", "  /api/v1/media/88/content  ")))
                .isEqualTo("/api/v1/media/88/content");
    }

    @Test
    void orderViewsExposePolicyAwarePayabilityAndBuyerNote() {
        OrderLine dualLine = OrderLine.of(100L, 1L, "双价立牌", "标准款", new BigDecimal("39.90"), 500L, 1);
        ShopOrder dualOrder = ShopOrder.create("EU20260924000099", 21L, 11L, List.of(dualLine), "key-note", NOW,
                OrderTestFixtures.pendingOrder("EU20260924000098", 21L, 11L, List.of(dualLine), null, NOW).shipment(),
                OrderTestFixtures.pendingOrder("EU20260924000098", 21L, 11L, List.of(dualLine), null, NOW).charges(),
                "  请发顺丰  ");

        OrderView allowed = OrderViews.of(dualOrder, null, true);
        assertThat(allowed.cashPayable()).isTrue();
        assertThat(allowed.pointsPayable()).isTrue();
        assertThat(allowed.buyerNote()).isEqualTo("请发顺丰");

        OrderView disabled = OrderViews.of(dualOrder, null, false);
        assertThat(disabled.cashPayable()).isTrue();
        assertThat(disabled.pointsPayable()).isFalse();
        assertThat(disabled.buyerNote()).isEqualTo("请发顺丰");
    }
}
