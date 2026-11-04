package com.eypasoft.euframe.commerce.evaluation.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;

/**
 * {@code commerce.product_evaluation} 的持久化映射。
 *
 * <p>提交时就定下来的列（商品、订单行、作者、星数、文字、是否匿名、是否默认好评、提交时间）一律
 * {@code updatable = false}：评价提交后不可修改，这条规则在映射层也落一道，
 * 哪天有人在适配器里误写了 setter 调用，Hibernate 也不会把它刷进库。
 * 之后只会变的是回复与屏蔽两组列，乐观锁防止两者并发时互相覆盖。</p>
 */
@Entity
@Table(name = "product_evaluation", schema = "commerce")
class ProductEvaluationEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "product_id", nullable = false, updatable = false)
    private Long productId;

    @Column(name = "order_line_id", updatable = false)
    private Long orderLineId;

    @Column(name = "author_user_id", nullable = false, updatable = false)
    private Long authorUserId;

    /** smallint：Hibernate 以 ddl-auto=validate 校验列型，映射成 short 才对得上。 */
    @Column(name = "score", nullable = false, updatable = false)
    private short score;

    @Column(name = "content", length = 500, updatable = false)
    private String content;

    @Column(name = "is_anonymous", nullable = false, updatable = false)
    private boolean anonymous;

    @Column(name = "is_system_default", nullable = false, updatable = false)
    private boolean systemDefault;

    @Column(name = "reply_content", length = 500)
    private String replyContent;

    @Column(name = "replied_at")
    private Instant repliedAt;

    @Column(name = "hidden_by")
    private Long hiddenBy;

    @Column(name = "hidden_reason", length = 200)
    private String hiddenReason;

    @Column(name = "hidden_at")
    private Instant hiddenAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    protected ProductEvaluationEntity() {
        // JPA 要求的无参构造
    }

    ProductEvaluationEntity(Long productId, Long orderLineId, Long authorUserId, short score, String content,
                            boolean anonymous, Instant createdAt) {
        this.productId = productId;
        this.orderLineId = orderLineId;
        this.authorUserId = authorUserId;
        this.score = score;
        this.content = content;
        this.anonymous = anonymous;
        this.createdAt = createdAt;
        this.updatedAt = createdAt;
    }

    void applyReply(String content, Instant repliedAt) {
        this.replyContent = content;
        this.repliedAt = repliedAt;
    }

    void applyHiding(Long hiddenBy, String reason, Instant hiddenAt) {
        this.hiddenBy = hiddenBy;
        this.hiddenReason = reason;
        this.hiddenAt = hiddenAt;
    }

    void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }

    Long getId() {
        return id;
    }

    Long getProductId() {
        return productId;
    }

    Long getOrderLineId() {
        return orderLineId;
    }

    Long getAuthorUserId() {
        return authorUserId;
    }

    short getScore() {
        return score;
    }

    String getContent() {
        return content;
    }

    boolean isAnonymous() {
        return anonymous;
    }

    /** 只有导入写得出 true：本站提交的评价都是买家写的，构造器因此不收这一位。 */
    boolean isSystemDefault() {
        return systemDefault;
    }

    String getReplyContent() {
        return replyContent;
    }

    Instant getRepliedAt() {
        return repliedAt;
    }

    Long getHiddenBy() {
        return hiddenBy;
    }

    String getHiddenReason() {
        return hiddenReason;
    }

    Instant getHiddenAt() {
        return hiddenAt;
    }

    Instant getCreatedAt() {
        return createdAt;
    }
}
