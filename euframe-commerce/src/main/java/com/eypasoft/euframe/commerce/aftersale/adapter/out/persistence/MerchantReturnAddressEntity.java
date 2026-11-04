package com.eypasoft.euframe.commerce.aftersale.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;

/** {@code commerce.merchant_return_address} 的持久化映射。主键就是店铺 id：一家店一份。 */
@Entity
@Table(name = "merchant_return_address", schema = "commerce")
class MerchantReturnAddressEntity {

    @Id
    @Column(name = "merchant_id", nullable = false, updatable = false)
    private Long merchantId;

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

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected MerchantReturnAddressEntity() {
        // JPA 要求的无参构造
    }

    MerchantReturnAddressEntity(Long merchantId) {
        this.merchantId = merchantId;
    }

    void apply(String receiverName, String receiverPhone, String province, String city, String district,
               String detail, String postalCode, Instant updatedAt) {
        this.receiverName = receiverName;
        this.receiverPhone = receiverPhone;
        this.province = province;
        this.city = city;
        this.district = district;
        this.detail = detail;
        this.postalCode = postalCode;
        this.updatedAt = updatedAt;
    }

    String getReceiverName() {
        return receiverName;
    }

    String getReceiverPhone() {
        return receiverPhone;
    }

    String getProvince() {
        return province;
    }

    String getCity() {
        return city;
    }

    String getDistrict() {
        return district;
    }

    String getDetail() {
        return detail;
    }

    String getPostalCode() {
        return postalCode;
    }
}
