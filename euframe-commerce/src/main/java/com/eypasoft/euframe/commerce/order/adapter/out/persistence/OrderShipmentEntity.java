package com.eypasoft.euframe.commerce.order.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import jakarta.persistence.Version;
import org.springframework.data.domain.Persistable;

import java.time.Instant;

/**
 * {@code commerce.order_shipment} 的持久化映射。
 *
 * <p>主键就是 {@code order_id}：与订单 1:1，不另发一个代理键——多一列自增 id
 * 需要额外的唯一约束，直接共享主键即可表达这份 1:1 从属关系。</p>
 *
 * <p>代价是 Spring Data 无法靠「id 为空」判断新旧，{@code save()} 会退化成
 * merge（先 SELECT 再 INSERT）。实现 {@link Persistable} 显式回答这个问题，
 * 这是 Spring Data 对「主键由调用方指定」的标准解法。</p>
 *
 * <p>收货字段是成交时刻的快照，落库后只有承运信息会被补写（见
 * {@code ck_order_shipment_shipped}），因此 receiver/地区几列都标了
 * {@code updatable = false}——快照被改写就不再是快照。</p>
 */
@Entity
@Table(name = "order_shipment", schema = "commerce")
public class OrderShipmentEntity implements Persistable<Long> {

    @Id
    @Column(name = "order_id", nullable = false, updatable = false)
    private Long orderId;

    @Column(name = "receiver_name", nullable = false, updatable = false, length = 60)
    private String receiverName;

    @Column(name = "receiver_phone", nullable = false, updatable = false, length = 30)
    private String receiverPhone;

    @Column(name = "province", nullable = false, updatable = false, length = 40)
    private String province;

    @Column(name = "city", nullable = false, updatable = false, length = 40)
    private String city;

    @Column(name = "district", updatable = false, length = 40)
    private String district;

    @Column(name = "detail", nullable = false, updatable = false, length = 200)
    private String detail;

    @Column(name = "postal_code", updatable = false, length = 12)
    private String postalCode;

    @Column(name = "carrier", length = 40)
    private String carrier;

    @Column(name = "tracking_no", length = 60)
    private String trackingNo;

    @Column(name = "shipped_at")
    private Instant shippedAt;

    @Column(name = "delivery_method", nullable = false, length = 16)
    private String deliveryMethod = "EXPRESS";

    @Column(name = "merchant_note", length = 300)
    private String merchantNote;

    @Column(name = "confirmed_at")
    private Instant confirmedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** 乐观锁：商户发货与买家确认收货撞同一单时，后提交的失败而不是静默覆盖。 */
    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    /**
     * 本次 {@code save()} 是不是插入。
     *
     * <p>{@code @Transient} 不落库：它只在适配器把实体交给仓储的那一瞬间有意义。
     * 从数据库读出来的实体走无参构造，默认 false，因此后续 save 都是更新。</p>
     */
    @Transient
    private boolean insert;

    protected OrderShipmentEntity() {
        // JPA 要求的无参构造
    }

    OrderShipmentEntity(Long orderId, String receiverName, String receiverPhone, String province,
                        String city, String district, String detail, String postalCode, Instant createdAt) {
        this.orderId = orderId;
        this.receiverName = receiverName;
        this.receiverPhone = receiverPhone;
        this.province = province;
        this.city = city;
        this.district = district;
        this.detail = detail;
        this.postalCode = postalCode;
        this.createdAt = createdAt;
        this.insert = true;
    }

    @Override
    public Long getId() {
        return orderId;
    }

    @Override
    public boolean isNew() {
        return insert;
    }

    Long getOrderId() {
        return orderId;
    }

    String getReceiverName() {
        return receiverName;
    }

    void recordExpressDelivery() {
        this.deliveryMethod = "EXPRESS";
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

    String getCarrier() {
        return carrier;
    }

    void setCarrier(String carrier) {
        this.carrier = carrier;
    }

    String getTrackingNo() {
        return trackingNo;
    }

    void setTrackingNo(String trackingNo) {
        this.trackingNo = trackingNo;
    }

    Instant getShippedAt() {
        return shippedAt;
    }

    void setShippedAt(Instant shippedAt) {
        this.shippedAt = shippedAt;
    }

    String getMerchantNote() {
        return merchantNote;
    }

    void setMerchantNote(String merchantNote) {
        this.merchantNote = merchantNote;
    }

    Instant getConfirmedAt() {
        return confirmedAt;
    }

    void setConfirmedAt(Instant confirmedAt) {
        this.confirmedAt = confirmedAt;
    }

    void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
