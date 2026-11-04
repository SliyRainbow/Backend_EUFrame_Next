package com.eypasoft.euframe.commerce.order.domain;

import com.eypasoft.euframe.common.exception.BusinessException;

import java.math.BigDecimal;

/**
 * 订单行：一件商品某个规格的成交快照。
 *
 * <p>快照是刻意的：成交之后商品改价、改名、下架甚至删除，都不能改写这张凭证。
 * {@code productId} / {@code skuId} 只作溯源引用（DB 侧 SET NULL），
 * 买家看到什么、付了多少钱，以行上的快照为准。</p>
 *
 * <p>两种价格（现金/积分）各自独立：未计价的货币其单价与行总额都为「空/0」，
 * 行总额恒等于单价×数量——与 {@code ck_order_line_total_*} 是双保险。
 * 积分行总额用精确乘法：数量与单价都有上限，正常情况下远不会溢出；
 * 真溢出了就该失败，而不是绕回一个很小的数，让人用几个积分买走整单。</p>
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
