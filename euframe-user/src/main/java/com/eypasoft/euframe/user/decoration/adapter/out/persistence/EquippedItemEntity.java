package com.eypasoft.euframe.user.decoration.adapter.out.persistence;

import com.eypasoft.euframe.user.api.DecorationKind;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;

/** {@code decoration.equipped_item} 的持久化映射。主键是槽位 (user_id, kind)：每人每种至多穿一件。 */
@Entity
@Table(name = "equipped_item", schema = "decoration")
class EquippedItemEntity {

    @EmbeddedId
    private SlotId id;

    @Column(name = "item_id", nullable = false)
    private Long itemId;

    @Column(name = "equipped_at", nullable = false)
    private Instant equippedAt;

    protected EquippedItemEntity() {
        // JPA 要求的无参构造
    }

    EquippedItemEntity(SlotId id) {
        this.id = id;
    }

    void wear(long itemId, Instant now) {
        this.itemId = itemId;
        this.equippedAt = now;
    }

    Long getItemId() {
        return itemId;
    }

    /** 槽位：谁的、哪一种。 */
    @Embeddable
    static class SlotId implements Serializable {

        private static final long serialVersionUID = 1L;

        @Column(name = "user_id", nullable = false)
        private Long userId;

        @Enumerated(EnumType.STRING)
        @Column(name = "kind", nullable = false, length = 16)
        private DecorationKind kind;

        protected SlotId() {
            // JPA 要求的无参构造
        }

        SlotId(Long userId, DecorationKind kind) {
            this.userId = userId;
            this.kind = kind;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) return true;
            if (!(other instanceof SlotId that)) return false;
            return Objects.equals(userId, that.userId) && kind == that.kind;
        }

        @Override
        public int hashCode() {
            return Objects.hash(userId, kind);
        }
    }
}
