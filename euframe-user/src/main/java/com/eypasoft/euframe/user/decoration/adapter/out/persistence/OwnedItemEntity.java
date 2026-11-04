package com.eypasoft.euframe.user.decoration.adapter.out.persistence;

import com.eypasoft.euframe.user.decoration.domain.OwnedItem;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;

/**
 * {@code decoration.owned_item} 的持久化映射。业务复合主键 (user_id, item_id)：
 * 「一个人对一件装扮只有一条拥有记录」本身就是主键要表达的事，续费改的是这一行。
 */
@Entity
@Table(name = "owned_item", schema = "decoration")
class OwnedItemEntity {

    @EmbeddedId
    private OwnedItemId id;

    @Column(name = "acquired_at", nullable = false, updatable = false)
    private Instant acquiredAt;

    @Column(name = "expires_at")
    private Instant expiresAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected OwnedItemEntity() {
        // JPA 要求的无参构造
    }

    OwnedItemEntity(OwnedItemId id, Instant acquiredAt) {
        this.id = id;
        this.acquiredAt = acquiredAt;
    }

    void apply(OwnedItem owned, Instant now) {
        this.expiresAt = owned.expiresAt();
        this.updatedAt = now;
    }

    OwnedItem toDomain() {
        return new OwnedItem(id.userId, id.itemId, acquiredAt, expiresAt);
    }

    Long getItemId() {
        return id.itemId;
    }

    /** 复合主键。JPA 要求可序列化且实现 equals/hashCode。 */
    @Embeddable
    static class OwnedItemId implements Serializable {

        private static final long serialVersionUID = 1L;

        @Column(name = "user_id", nullable = false)
        private Long userId;

        @Column(name = "item_id", nullable = false)
        private Long itemId;

        protected OwnedItemId() {
            // JPA 要求的无参构造
        }

        OwnedItemId(Long userId, Long itemId) {
            this.userId = userId;
            this.itemId = itemId;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) return true;
            if (!(other instanceof OwnedItemId that)) return false;
            return Objects.equals(userId, that.userId) && Objects.equals(itemId, that.itemId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(userId, itemId);
        }
    }
}
