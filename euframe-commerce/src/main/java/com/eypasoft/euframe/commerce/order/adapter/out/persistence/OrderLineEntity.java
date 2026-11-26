package com.eypasoft.euframe.commerce.order.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * {@code commerce.order_line} 的持久化映射。
 *
 * <p>行上的字段几乎全是成交快照：{@code product_id}/{@code sku_id} 只是溯源引用
 * （SET NULL），买家看到什么、付了多少钱，以快照列为准。</p>
 */
@Entity
@Table(name = "order_line", schema = "commerce")
public class OrderLineEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "order_id", nullable = false, updatable = false)
    private Long orderId;

    @Column(name = "product_id", updatable = false)
    private Long productId;

    @Column(name = "sku_id", updatable = false)
    private Long skuId;

    @Column(name = "product_title", nullable = false, length = 120)
    private String productTitle;

    @Column(name = "sku_name", nullable = false, length = 80)
    private String skuName;

    @Column(name = "image_url", length = 500)
    private String imageUrl;

    @Column(name = "unit_price_amount")
    private BigDecimal unitPriceAmount;

    @Column(name = "unit_price_points")
    private Long unitPricePoints;

    @Column(name = "quantity", nullable = false)
    private Integer quantity;

    @Column(name = "line_total_amount", nullable = false)
    private BigDecimal lineTotalAmount;

    @Column(name = "line_total_points", nullable = false)
    private Long lineTotalPoints;

    @Column(name = "created_at", nullable = false, updatable = false, insertable = false)
    private Instant createdAt;

    protected OrderLineEntity() {
        // JPA 要求的无参构造
    }

    OrderLineEntity(Long orderId) {
        this.orderId = orderId;
    }

    Long getId() {
        return id;
    }

    Long getOrderId() {
        return orderId;
    }

    Long getProductId() {
        return productId;
    }

    void setProductId(Long productId) {
        this.productId = productId;
    }

    Long getSkuId() {
        return skuId;
    }

    void setSkuId(Long skuId) {
        this.skuId = skuId;
    }

    String getProductTitle() {
        return productTitle;
    }

    void setProductTitle(String productTitle) {
        this.productTitle = productTitle;
    }

    String getSkuName() {
        return skuName;
    }

    void setSkuName(String skuName) {
        this.skuName = skuName;
    }

    String getImageUrl() {
        return imageUrl;
    }

    void setImageUrl(String imageUrl) {
        this.imageUrl = imageUrl;
    }

    BigDecimal getUnitPriceAmount() {
        return unitPriceAmount;
    }

    void setUnitPriceAmount(BigDecimal unitPriceAmount) {
        this.unitPriceAmount = unitPriceAmount;
    }

    Long getUnitPricePoints() {
        return unitPricePoints;
    }

    void setUnitPricePoints(Long unitPricePoints) {
        this.unitPricePoints = unitPricePoints;
    }

    Integer getQuantity() {
        return quantity;
    }

    void setQuantity(Integer quantity) {
        this.quantity = quantity;
    }

    BigDecimal getLineTotalAmount() {
        return lineTotalAmount;
    }

    void setLineTotalAmount(BigDecimal lineTotalAmount) {
        this.lineTotalAmount = lineTotalAmount;
    }

    Long getLineTotalPoints() {
        return lineTotalPoints;
    }

    void setLineTotalPoints(Long lineTotalPoints) {
        this.lineTotalPoints = lineTotalPoints;
    }
}
