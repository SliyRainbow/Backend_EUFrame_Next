package com.eypasoft.euframe.commerce.payment.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import java.io.Serializable;
import java.math.BigDecimal;
import java.util.Objects;

/** JPA entity for {@code commerce.payment_group_order}. */
@Entity
@Table(name = "payment_group_order", schema = "commerce")
public class PaymentGroupOrderEntity {

    @EmbeddedId
    private Key id;

    @Column(name = "share_amount", nullable = false, updatable = false)
    private BigDecimal shareAmount;

    protected PaymentGroupOrderEntity() {
        // Required by JPA
    }

    PaymentGroupOrderEntity(Long groupId, Long orderId, BigDecimal shareAmount) {
        this.id = new Key(groupId, orderId);
        this.shareAmount = shareAmount;
    }

    Long getGroupId() {
        return id.groupId;
    }

    Long getOrderId() {
        return id.orderId;
    }

    BigDecimal getShareAmount() {
        return shareAmount;
    }

    @Embeddable
    public static class Key implements Serializable {

        @Column(name = "group_id", nullable = false, updatable = false)
        private Long groupId;

        @Column(name = "order_id", nullable = false, updatable = false)
        private Long orderId;

        protected Key() {
            // Required by JPA
        }

        Key(Long groupId, Long orderId) {
            this.groupId = groupId;
            this.orderId = orderId;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof Key key)) {
                return false;
            }
            return Objects.equals(groupId, key.groupId) && Objects.equals(orderId, key.orderId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(groupId, orderId);
        }
    }
}
