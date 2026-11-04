package com.eypasoft.euframe.user.decoration.adapter.out.persistence;

import com.eypasoft.euframe.user.api.DecorationKind;
import com.eypasoft.euframe.user.decoration.domain.CatalogItem;
import com.eypasoft.euframe.user.decoration.domain.DecorationLook;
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

/** {@code decoration.catalog_item} 的持久化映射。种类只在新建时写入。 */
@Entity
@Table(name = "catalog_item", schema = "decoration")
class CatalogItemEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, updatable = false)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, updatable = false, length = 16)
    private DecorationKind kind;

    @Column(name = "name", nullable = false, length = 40)
    private String name;

    @Column(name = "description", length = 200)
    private String description;

    @Column(name = "image_url", length = 500)
    private String imageUrl;

    @Column(name = "title_text", length = 12)
    private String titleText;

    @Column(name = "color", length = 7)
    private String color;

    @Column(name = "price_points")
    private Long pricePoints;

    @Column(name = "price_amount", precision = 19, scale = 2)
    private BigDecimal priceAmount;

    @Column(name = "duration_days")
    private Integer durationDays;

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

    protected CatalogItemEntity() {
        // JPA 要求的无参构造
    }

    CatalogItemEntity(DecorationKind kind, Instant createdAt) {
        this.kind = kind;
        this.createdAt = createdAt;
    }

    void apply(CatalogItem item, Instant now) {
        DecorationLook.Fields look = item.look().fields();
        this.name = item.name();
        this.description = item.description();
        this.imageUrl = look.imageUrl();
        this.titleText = look.titleText();
        this.color = look.color();
        this.pricePoints = item.price().points();
        this.priceAmount = item.price().amount();
        this.durationDays = item.durationDays();
        this.listed = item.listed();
        this.sortOrder = item.sortOrder();
        this.updatedAt = now;
    }

    CatalogItem toDomain() {
        return new CatalogItem(id, kind, name, description,
                DecorationLook.of(kind, imageUrl, titleText, color),
                new WalletPrice(pricePoints, priceAmount), durationDays, listed, sortOrder);
    }

    Long getId() {
        return id;
    }
}
