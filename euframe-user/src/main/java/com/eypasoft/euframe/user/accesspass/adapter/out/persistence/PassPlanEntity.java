package com.eypasoft.euframe.user.accesspass.adapter.out.persistence;

import com.eypasoft.euframe.user.accesspass.domain.PassPlan;
import com.eypasoft.euframe.user.accesspass.domain.PassRating;
import com.eypasoft.euframe.user.ledger.domain.WalletPrice;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.math.BigDecimal;
import java.time.Instant;

/** {@code identity.content_access_pass_plan} 的持久化映射。 */
@Entity
@Table(name = "content_access_pass_plan", schema = "identity")
class PassPlanEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, updatable = false)
    private Long id;

    @Column(name = "name", nullable = false, length = 40)
    private String name;

    @Column(name = "description", length = 200)
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(name = "max_rating", nullable = false, length = 16)
    private PassRating maxRating;

    @Column(name = "duration_days")
    private Integer durationDays;

    @Column(name = "price_points")
    private Long pricePoints;

    @Column(name = "price_amount", precision = 19, scale = 2)
    private BigDecimal priceAmount;

    @Column(name = "listed", nullable = false)
    private boolean listed;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected PassPlanEntity() {
        // JPA 要求的无参构造
    }

    PassPlanEntity(Instant createdAt) {
        this.createdAt = createdAt;
    }

    void apply(PassPlan plan, Instant now) {
        this.name = plan.name();
        this.description = plan.description();
        this.maxRating = plan.rating();
        this.durationDays = plan.durationDays();
        this.pricePoints = plan.price().points();
        this.priceAmount = plan.price().amount();
        this.listed = plan.listed();
        this.sortOrder = plan.sortOrder();
        this.updatedAt = now;
    }

    PassPlan toDomain() {
        return new PassPlan(id, name, description, maxRating, durationDays, new WalletPrice(pricePoints, priceAmount),
                listed, sortOrder);
    }
}
