package com.eypasoft.euframe.commerce.order.domain;

import com.eypasoft.euframe.common.exception.BusinessException;

import java.math.BigDecimal;

/**
 * 商品规格的成交快照。
 *
 * <p>商品和规格标识仅用于溯源，其后续变更不影响快照。现金和积分分别计价，
 * 行总额由单价与数量精确计算，并与数据库金额约束一致。</p>
 */
public record OrderLine(
        long id,
        Long productId,
        Long skuId,
        String productTitle,
        String skuName,
        BigDecimal unitPriceAmount,
        Long unitPricePoints,
        int quantity
) {
    /** 未落库的新行用它占位，与 Product.UNSAVED_ID 同义。 */
    public static final long UNSAVED_ID = 0L;

    /**
     * 同一规格一次最多买几件。挡住手误与恶意的巨量数量，也让行总额的乘法远离溢出；
     * 购物车条目用同一个上限，库里的 {@code ck_order_line_quantity}、{@code ck_cart_item_quantity} 兜底。
     */
    public static final int MAX_QUANTITY = 999;

    public OrderLine {
        if (productTitle == null || productTitle.isBlank()) {
            throw new IllegalArgumentException("order line needs a product title snapshot");
        }
        if (skuName == null || skuName.isBlank()) {
            throw new IllegalArgumentException("order line needs a sku name snapshot");
        }
        if (unitPriceAmount == null && unitPricePoints == null) {
            // 白给的订单行会让「这件商品卖了什么价」无从对账
            throw new BusinessException(400, "commerce.order.line_no_price", "订单行至少要有一种价格");
        }
        if (unitPriceAmount != null && unitPriceAmount.signum() <= 0) {
            throw new IllegalArgumentException("unit price amount must be positive");
        }
        if (unitPricePoints != null && unitPricePoints <= 0) {
            throw new IllegalArgumentException("unit price points must be positive");
        }
        requireValidQuantity(quantity);
    }

    /** 从当前商品/规格生成快照行。 */
    public static OrderLine of(Long productId, Long skuId, String productTitle, String skuName,
                               BigDecimal unitPriceAmount, Long unitPricePoints, int quantity) {
        return new OrderLine(UNSAVED_ID, productId, skuId, productTitle, skuName,
                unitPriceAmount, unitPricePoints, quantity);
    }

    /** 购买数量的唯一校验口径，订单行与购物车条目共用。 */
    public static void requireValidQuantity(int quantity) {
        if (quantity <= 0) {
            throw new BusinessException(400, "commerce.order.quantity_invalid", "购买数量必须为正");
        }
        if (quantity > MAX_QUANTITY) {
            throw new BusinessException(400, "commerce.order.quantity_too_large",
                    "同一规格一次最多购买 " + MAX_QUANTITY + " 件");
        }
    }

    public BigDecimal lineTotalAmount() {
        return unitPriceAmount == null ? BigDecimal.ZERO : unitPriceAmount.multiply(BigDecimal.valueOf(quantity));
    }

    public long lineTotalPoints() {
        return unitPricePoints == null ? 0L : Math.multiplyExact(unitPricePoints, (long) quantity);
    }

    /** 积分价（用于积分支付判定每行都可积分）。 */
    public boolean payableByPoints() {
        return unitPricePoints != null;
    }

    /** 现金价（用于余额与现金通道判定每行都可现金支付）。 */
    public boolean payableByCash() {
        return unitPriceAmount != null;
    }
}
