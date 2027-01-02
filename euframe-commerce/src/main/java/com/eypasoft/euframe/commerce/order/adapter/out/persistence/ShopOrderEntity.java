package com.eypasoft.euframe.commerce.order.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * {@code commerce.shop_order} 的持久化映射。
 *
 * <p>与 {@code order_line} 不用 {@code @OneToMany} 关联：全仓没有一处 JPA 关联映射，
 * 一律是扁平实体 + 适配器显式组装（与 product 子域同一惯例）。</p>
 */
@Entity
@Table(name = "shop_order", schema = "commerce")
public class ShopOrderEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "order_no", nullable = false, updatable = false, length = 32)
    private String orderNo;

    @Column(name = "buyer_user_id", nullable = false, updatable = false)
    private Long buyerUserId;

    @Column(name = "merchant_id", nullable = false, updatable = false)
    private Long merchantId;

    @Column(name = "status", nullable = false, length = 24)
    private String status;

    @Column(name = "total_amount", nullable = false)
    private BigDecimal totalAmount;

    @Column(name = "total_points", nullable = false)
    private Long totalPoints;

    /** 开单时算定的运费，之后不变。 */
    @Column(name = "shipping_amount", nullable = false, updatable = false)
    private BigDecimal shippingAmount;

    @Column(name = "shipping_points", nullable = false, updatable = false)
    private Long shippingPoints;

    /** 开单时算定的满减，之后不变。 */
    @Column(name = "discount_amount", nullable = false, updatable = false)
    private BigDecimal discountAmount;

    @Column(name = "idempotency_key", updatable = false, length = 80)
    private String idempotencyKey;

    @Column(name = "payment_method", length = 16)
    private String paymentMethod;

    @Column(name = "paid_at")
    private Instant paidAt;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Column(name = "cancel_reason", length = 300)
    private String cancelReason;

    @Column(name = "buyer_note", updatable = false, length = 300)
    private String buyerNote;

    @Column(name = "settled_at")
    private Instant settledAt;

    @Column(name = "settlement_mode", nullable = false, updatable = false, length = 16)
    private String settlementMode = "AUTOMATIC";

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** 乐观锁：买家取消与系统超时取消撞同一单时，后提交的失败而不是静默覆盖。 */
    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected ShopOrderEntity() {
        // JPA 要求的无参构造
    }

    ShopOrderEntity(String orderNo, Long buyerUserId, Long merchantId, String idempotencyKey, Instant createdAt) {
        this(orderNo, buyerUserId, merchantId, idempotencyKey, createdAt, null);
    }

    ShopOrderEntity(String orderNo, Long buyerUserId, Long merchantId, String idempotencyKey, Instant createdAt,
                    String buyerNote) {
        this.orderNo = orderNo;
        this.buyerUserId = buyerUserId;
        this.merchantId = merchantId;
        this.idempotencyKey = idempotencyKey;
        this.createdAt = createdAt;
        this.buyerNote = buyerNote;
    }

    Long getId() {
        return id;
    }

    String getOrderNo() {
        return orderNo;
    }

    Long getBuyerUserId() {
        return buyerUserId;
    }

    Long getMerchantId() {
        return merchantId;
    }

    String getStatus() {
        return status;
    }

    void setStatus(String status) {
        this.status = status;
    }

    void setTotalAmount(BigDecimal totalAmount) {
        this.totalAmount = totalAmount;
    }

    void setTotalPoints(Long totalPoints) {
        this.totalPoints = totalPoints;
    }

    BigDecimal getShippingAmount() {
        return shippingAmount;
    }

    Long getShippingPoints() {
        return shippingPoints;
    }

    BigDecimal getDiscountAmount() {
        return discountAmount;
    }

    void setCharges(BigDecimal shippingAmount, Long shippingPoints, BigDecimal discountAmount) {
        this.shippingAmount = shippingAmount;
        this.shippingPoints = shippingPoints;
        this.discountAmount = discountAmount;
    }

    String getIdempotencyKey() {
        return idempotencyKey;
    }

    String getPaymentMethod() {
        return paymentMethod;
    }

    void setPaymentMethod(String paymentMethod) {
        this.paymentMethod = paymentMethod;
    }

    Instant getPaidAt() {
        return paidAt;
    }

    void setPaidAt(Instant paidAt) {
        this.paidAt = paidAt;
    }

    Instant getCancelledAt() {
        return cancelledAt;
    }

    void setCancelledAt(Instant cancelledAt) {
        this.cancelledAt = cancelledAt;
    }

    String getCancelReason() {
        return cancelReason;
    }

    void setCancelReason(String cancelReason) {
        this.cancelReason = cancelReason;
    }

    String getBuyerNote() {
        return buyerNote;
    }

    Instant getSettledAt() {
        return settledAt;
    }

    boolean automaticSettlement() {
        return "AUTOMATIC".equals(settlementMode);
    }

    void setSettledAt(Instant settledAt) {
        this.settledAt = settledAt;
    }

    Instant getCreatedAt() {
        return createdAt;
    }

    void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
