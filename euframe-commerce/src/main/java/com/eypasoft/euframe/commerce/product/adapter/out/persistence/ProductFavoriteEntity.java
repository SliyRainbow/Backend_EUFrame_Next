package com.eypasoft.euframe.commerce.product.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;

/**
 * {@code commerce.product_favorite} 的持久化映射。
 *
 * <p>用业务复合主键 (user_id, product_id) 而不是加代理 id：
 * 「同一个人对同一件商品只能收藏一次」本身就是主键要表达的事，
 * 引入代理键反而要额外加唯一约束来维持同一条规则（与 forum.topic_favorite 同一取舍）。</p>
 */
@Entity
@Table(name = "product_favorite", schema = "commerce")
class ProductFavoriteEntity {

    @EmbeddedId
    private ProductFavoriteId id;

    @Column(name = "created_at", nullable = false, updatable = false, insertable = false)
    private Instant createdAt;

    protected ProductFavoriteEntity() {
        // JPA 要求的无参构造
    }

    ProductFavoriteEntity(ProductFavoriteId id) {
        this.id = id;
    }

    ProductFavoriteId getId() {
        return id;
    }

    /** 复合主键。JPA 要求可序列化且实现 equals/hashCode。 */
    @Embeddable
    static class ProductFavoriteId implements Serializable {

        private static final long serialVersionUID = 1L;

        @Column(name = "user_id", nullable = false)
        private Long userId;

        @Column(name = "product_id", nullable = false)
        private Long productId;

        protected ProductFavoriteId() {
            // JPA 要求的无参构造
        }

        ProductFavoriteId(Long userId, Long productId) {
            this.userId = userId;
            this.productId = productId;
        }

        Long getUserId() {
            return userId;
        }

        Long getProductId() {
            return productId;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) return true;
            if (!(other instanceof ProductFavoriteId that)) return false;
            return Objects.equals(userId, that.userId) && Objects.equals(productId, that.productId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(userId, productId);
        }
    }
}
