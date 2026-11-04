package com.eypasoft.euframe.commerce.product.domain;

import com.eypasoft.euframe.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProductSkuTest {

    private static final SkuPricing PRICING = new SkuPricing(new BigDecimal("39.90"), null, null);

    private static ProductSku sku(Integer stock) {
        return ProductSku.create(null, "标准款", PRICING, stock, 0, null);
    }

    @Test
    void stockCannotBeNegative() {
        assertThatThrownBy(() -> sku(-1))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("库存不能为负");
    }

    @Test
    void stockHasAnUpperBoundOnWrite() {
        // 手误多打几个 0 的库存挡在写入时；回补库存的加法也就远离 integer 列的上限
        assertThatCode(() -> sku(ProductSku.MAX_STOCK_QUANTITY)).doesNotThrowAnyException();
        assertThatThrownBy(() -> sku(ProductSku.MAX_STOCK_QUANTITY + 1))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("库存不能超过");
    }

    @Test
    void storedStockIsRestoredAsIsEvenAboveTodaysLimit() {
        // 从库里读出来的数量只还原事实：上限调过，旧数据也不该读不出来
        ProductSku stored = ProductSku.rehydrate(1L, null, "标准款", PRICING,
                ProductSku.MAX_STOCK_QUANTITY + 5, 0, true, null);

        assertThat(stored.stockQuantity()).isEqualTo(ProductSku.MAX_STOCK_QUANTITY + 5);
    }

    @Test
    void canFulfillChecksActiveAndStock() {
        ProductSku sku = sku(2);

        assertThat(sku.canFulfill(2)).isTrue();
        assertThat(sku.canFulfill(3)).isFalse();
        assertThat(sku.canFulfill(0)).isFalse();
    }
}
