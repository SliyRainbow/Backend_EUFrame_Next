package com.eypasoft.euframe.commerce.order.application;

import com.eypasoft.euframe.commerce.application.port.in.OrderView;
import com.eypasoft.euframe.commerce.merchant.application.MerchantSummary;
import com.eypasoft.euframe.commerce.order.domain.OrderLine;
import com.eypasoft.euframe.commerce.order.domain.OrderTestFixtures;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 订单视图的店铺名片。
 *
 * <p>买家、商户后台、平台后台与下单 / 支付 / 发货的返回值都经这一个转换出视图，
 * 钉住它就钉住了「每张订单都带店铺名与头像」；店铺查不到时两者一起留空，由展示层兜底。</p>
 */
class OrderViewsTest {

    private static final Instant NOW = Instant.parse("2026-09-24T08:00:00Z");

    private static ShopOrder order() {
        OrderLine line = OrderLine.of(100L, 1L, "亚克力立牌", "标准款", new BigDecimal("39.90"), null, 1);
        return OrderTestFixtures.pendingOrder("EU20260924000001", 21L, 11L, List.of(line), "key-1", NOW);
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
}
