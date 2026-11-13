package com.eypasoft.euframe.commerce.order.domain;

import com.eypasoft.euframe.common.exception.BusinessException;

import java.time.Instant;
import java.util.Objects;

/**
 * {@link ShopOrder} 聚合内的收货快照与承运信息。
 *
 * <p>发货方法仅供订单聚合调用，运单信息与订单状态同事务提交。
 * 收货快照与 {@link OrderLine} 一样，不受后续地址簿变更影响。</p>
 */
public final class OrderShipment {

    public static final int CARRIER_MAX_LENGTH = 40;
    public static final int TRACKING_NO_MAX_LENGTH = 60;
    public static final int NOTE_MAX_LENGTH = 300;

    private final Consignee consignee;

    private String carrier;
    private String trackingNo;
    private Instant shippedAt;
    private String merchantNote;
    private Instant confirmedAt;

    private OrderShipment(Consignee consignee, String carrier, String trackingNo,
                          Instant shippedAt, String merchantNote, Instant confirmedAt) {
        this.consignee = Objects.requireNonNull(consignee, "consignee");
        this.carrier = carrier;
        this.trackingNo = trackingNo;
        this.shippedAt = shippedAt;
        this.merchantNote = merchantNote;
        this.confirmedAt = confirmedAt;
    }

    /** 下单时创建：只有收货快照，尚未发货。 */
    public static OrderShipment of(Consignee consignee) {
        return new OrderShipment(consignee, null, null, null, null, null);
    }

    /** 从存储重建。适配器专用：只还原既有事实。 */
    public static OrderShipment rehydrate(Consignee consignee, String carrier, String trackingNo,
                                          Instant shippedAt, String merchantNote, Instant confirmedAt) {
        return new OrderShipment(consignee, carrier, trackingNo, shippedAt, merchantNote, confirmedAt);
    }

    /**
     * 登记发货。承运商与运单号都必填——只给单号而不说是哪家快递，
     * 买家拿着单号也不知道该去哪查（DB 侧 {@code ck_order_shipment_shipped} 是同一条规则的兜底）。
     */
    void ship(String carrier, String trackingNo, String note, Instant now) {
        if (shippedAt != null) {
            throw new BusinessException(409, "commerce.order.already_shipped", "该订单已经发过货了");
        }
        this.carrier = requireText(carrier, CARRIER_MAX_LENGTH,
                "commerce.order.carrier_required", "请填写承运商");
        this.trackingNo = requireText(trackingNo, TRACKING_NO_MAX_LENGTH,
                "commerce.order.tracking_no_required", "请填写运单号");
        this.merchantNote = optionalText(note);
        this.shippedAt = Objects.requireNonNull(now, "now");
    }

    /** 确认收货。由买家点击或超时自动触发，时间用于对账与售后时效。 */
    void confirm(Instant now) {
        if (shippedAt == null) {
            throw new BusinessException(409, "commerce.order.not_shipped", "订单尚未发货");
        }
        this.confirmedAt = Objects.requireNonNull(now, "now");
    }

    /** 是否已经发出。订单状态机据此判断能否确认收货。 */
    public boolean isShipped() {
        return shippedAt != null;
    }

    public Consignee consignee() {
        return consignee;
    }

    public String carrier() {
        return carrier;
    }

    public String trackingNo() {
        return trackingNo;
    }

    public Instant shippedAt() {
        return shippedAt;
    }

    public String merchantNote() {
        return merchantNote;
    }

    public Instant confirmedAt() {
        return confirmedAt;
    }

    private static String requireText(String value, int maxLength, String messageKey, String message) {
        String trimmed = value == null ? "" : value.strip();
        if (trimmed.isEmpty()) {
            throw new BusinessException(400, messageKey, message);
        }
        if (trimmed.length() > maxLength) {
            throw new BusinessException(400, messageKey, message + "（最多 " + maxLength + " 字）");
        }
        return trimmed;
    }

    private static String optionalText(String value) {
        if (value == null) return null;
        String trimmed = value.strip();
        if (trimmed.isEmpty()) return null;
        if (trimmed.length() > NOTE_MAX_LENGTH) {
            throw new BusinessException(400, "commerce.order.ship_note_too_long", "发货备注过长");
        }
        return trimmed;
    }
}
