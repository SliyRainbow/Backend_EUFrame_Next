package com.eypasoft.euframe.commerce.aftersale.adapter.out.persistence;

import com.eypasoft.euframe.commerce.aftersale.domain.ReturnDestination;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;

/** {@code commerce.after_sale} 的持久化映射。只在适配器层出现。 */
@Entity
@Table(name = "after_sale", schema = "commerce")
class AfterSaleEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "order_id", nullable = false, updatable = false)
    private Long orderId;

    @Column(name = "type", nullable = false, updatable = false, length = 24)
    private String type;

    @Column(name = "status", nullable = false, length = 24)
    private String status;

    @Column(name = "reason", nullable = false, updatable = false, length = 500)
    private String reason;

    @Column(name = "resolution_note", length = 500)
    private String resolutionNote;

    @Column(name = "due_at")
    private Instant dueAt;

    @Column(name = "return_receiver_name", length = 60)
    private String returnReceiverName;

    @Column(name = "return_receiver_phone", length = 30)
    private String returnReceiverPhone;

    @Column(name = "return_receiver_address", length = 320)
    private String returnReceiverAddress;

    @Column(name = "return_carrier", length = 40)
    private String returnCarrier;

    @Column(name = "return_tracking_no", length = 60)
    private String returnTrackingNo;

    @Column(name = "return_shipped_at")
    private Instant returnShippedAt;

    /** 由领域写入（申请的时刻），各步期限都从它算起，所以不用数据库的默认值。 */
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "closed_at")
    private Instant closedAt;

    /** 乐观锁之外的兜底：改售后单的事务都先锁订单行、再锁本行。 */
    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected AfterSaleEntity() {
        // JPA 要求的无参构造
    }

    AfterSaleEntity(Long orderId, String type, String reason, Instant createdAt) {
        this.orderId = orderId;
        this.type = type;
        this.reason = reason;
        this.createdAt = createdAt;
    }

    void apply(String status, String resolutionNote, Instant dueAt, ReturnDestination returnTo,
               String returnCarrier, String returnTrackingNo, Instant returnShippedAt, Instant closedAt,
               Instant updatedAt) {
        this.status = status;
        this.resolutionNote = resolutionNote;
        this.dueAt = dueAt;
        this.returnReceiverName = returnTo == null ? null : returnTo.receiverName();
        this.returnReceiverPhone = returnTo == null ? null : returnTo.receiverPhone();
        this.returnReceiverAddress = returnTo == null ? null : returnTo.address();
        this.returnCarrier = returnCarrier;
        this.returnTrackingNo = returnTrackingNo;
        this.returnShippedAt = returnShippedAt;
        this.closedAt = closedAt;
        this.updatedAt = updatedAt;
    }

    Long getId() {
        return id;
    }

    Long getOrderId() {
        return orderId;
    }

    String getType() {
        return type;
    }

    String getStatus() {
        return status;
    }

    String getReason() {
        return reason;
    }

    String getResolutionNote() {
        return resolutionNote;
    }

    Instant getDueAt() {
        return dueAt;
    }

    /** 三列同生共死（{@code ck_after_sale_return_receiver}）：没有时为 null。 */
    ReturnDestination getReturnDestination() {
        return returnReceiverName == null ? null
                : new ReturnDestination(returnReceiverName, returnReceiverPhone, returnReceiverAddress);
    }

    String getReturnCarrier() {
        return returnCarrier;
    }

    String getReturnTrackingNo() {
        return returnTrackingNo;
    }

    Instant getReturnShippedAt() {
        return returnShippedAt;
    }

    Instant getCreatedAt() {
        return createdAt;
    }

    Instant getClosedAt() {
        return closedAt;
    }
}
