package com.eypasoft.euframe.commerce.order.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;

/** {@code commerce.shipping_address} 的持久化映射。 */
@Entity
@Table(name = "shipping_address", schema = "commerce")
public class ShippingAddressEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @Column(name = "receiver_name", nullable = false, length = 60)
    private String receiverName;

    @Column(name = "receiver_phone", nullable = false, length = 30)
    private String receiverPhone;

    @Column(name = "province", nullable = false, length = 40)
    private String province;

    @Column(name = "city", nullable = false, length = 40)
    private String city;

    @Column(name = "district", length = 40)
    private String district;

    @Column(name = "detail", nullable = false, length = 200)
    private String detail;

    @Column(name = "postal_code", length = 12)
    private String postalCode;

    @Column(name = "is_default", nullable = false)
    private boolean defaultAddress;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** 乐观锁：同一地址被两个页签同时编辑时，后提交的失败而不是静默覆盖。 */
    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected ShippingAddressEntity() {
        // JPA 要求的无参构造
    }

    ShippingAddressEntity(Long userId, Instant createdAt) {
        this.userId = userId;
        this.createdAt = createdAt;
    }

    Long getId() {
        return id;
    }

    Long getUserId() {
        return userId;
    }

    String getReceiverName() {
        return receiverName;
    }

    void setReceiverName(String receiverName) {
        this.receiverName = receiverName;
    }

    String getReceiverPhone() {
        return receiverPhone;
    }

    void setReceiverPhone(String receiverPhone) {
        this.receiverPhone = receiverPhone;
    }

    String getProvince() {
        return province;
    }

    void setProvince(String province) {
        this.province = province;
    }

    String getCity() {
        return city;
    }

    void setCity(String city) {
        this.city = city;
    }

    String getDistrict() {
        return district;
    }

    void setDistrict(String district) {
        this.district = district;
    }

    String getDetail() {
        return detail;
    }

    void setDetail(String detail) {
        this.detail = detail;
    }

    String getPostalCode() {
        return postalCode;
    }

    void setPostalCode(String postalCode) {
        this.postalCode = postalCode;
    }

    boolean isDefaultAddress() {
        return defaultAddress;
    }

    void setDefaultAddress(boolean defaultAddress) {
        this.defaultAddress = defaultAddress;
    }

    void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
