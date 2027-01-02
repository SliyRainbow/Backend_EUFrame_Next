package com.eypasoft.euframe.commerce.order.domain;

import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.domain.PaymentMethod;
import com.eypasoft.euframe.common.exception.BusinessException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * 单个商户的订单聚合，包含成交明细、费用与收货快照。
 *
 * <p>状态变更由本聚合校验：待付款订单可取消，已付款订单退款须经售后流程。
 * {@link OrderShipment} 与发货状态一同更新，商品和店铺后续变更不修改成交快照。</p>
 *
 * <p>{@link OrderCharges} 保存下单时的运费与优惠。{@link #markSettled} 记录商户结算时间；
 * 已结算订单不可退款，由领域规则与数据库约束共同保证。</p>
 */
public final class ShopOrder {

    /** 未落库的新订单用它占位。 */
    public static final long UNSAVED_ID = 0L;

    /** 买家订单备注最大长度，与 {@link OrderShipment#NOTE_MAX_LENGTH} 及取消理由保持一致。 */
    public static final int BUYER_NOTE_MAX_LENGTH = 300;

    private final long id;
    private final String orderNo;
    private final long buyerUserId;
    private final long merchantId;
    private final String idempotencyKey;
    private final String buyerNote;
    private final List<OrderLine> lines;
    private final OrderCharges charges;
    private final BigDecimal totalAmount;
    private final long totalPoints;
    private final Instant createdAt;
    /** 开单时就有；只有收货功能上线（V57）之前的旧单为 null。 */
    private final OrderShipment shipment;

    private OrderStatus status;
    private PaymentMethod paymentMethod;
    private Instant paidAt;
    private Instant cancelledAt;
    private String cancelReason;
    private Instant settledAt;
    private boolean automaticSettlement = true;

    private ShopOrder(long id, String orderNo, long buyerUserId, long merchantId,
                      String idempotencyKey, List<OrderLine> lines,
                      OrderStatus status, PaymentMethod paymentMethod, Instant paidAt,
                      Instant cancelledAt, String cancelReason, Instant createdAt, OrderShipment shipment,
                      Instant settledAt, OrderCharges charges, String buyerNote) {
        if (lines == null || lines.isEmpty()) {
            throw new IllegalArgumentException("order needs at least one line");
        }
        Objects.requireNonNull(charges, "charges");
        OrderGoods goods = OrderGoods.of(lines);
        // 运费与满减只能按订单付得了的那种计价算：每行都收现金才有现金运费与满减，每行都收积分才有积分运费
        boolean touchesCash = charges.shippingAmount().signum() > 0 || charges.discountAmount().signum() > 0;
        if (touchesCash && !goods.cashPayable()) {
            throw new IllegalArgumentException("cash charges on an order that cannot be paid in cash");
        }
        if (charges.shippingPoints() > 0 && !goods.pointsPayable()) {
            throw new IllegalArgumentException("points shipping on an order that cannot be paid in points");
        }
        // 满减永远少于商品金额：一张单不会被减成 0 元或负数
        if (charges.discountAmount().signum() > 0 && charges.discountAmount().compareTo(goods.amount()) >= 0) {
            throw new IllegalArgumentException("discount must stay below the goods amount");
        }
        this.id = id;
        this.orderNo = Objects.requireNonNull(orderNo, "orderNo");
        this.buyerUserId = buyerUserId;
        this.merchantId = merchantId;
        this.idempotencyKey = idempotencyKey;
        this.buyerNote = buyerNote;
        this.lines = List.copyOf(lines);
        this.charges = charges;
        this.totalAmount = goods.payableAmount(charges);
        this.totalPoints = goods.payablePoints(charges);
        this.status = Objects.requireNonNull(status, "status");
        this.paymentMethod = paymentMethod;
        this.paidAt = paidAt;
        this.cancelledAt = cancelledAt;
        this.cancelReason = cancelReason;
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
        this.shipment = shipment;
        this.settledAt = settledAt;
    }

    /**
     * 开单：从结算得到的快照行、运费与满减算出总额。
     *
     * <p>必须带 {@code shipment}——没有收货人的订单开出来就是一张永远发不出去的单，
     * 不如在开单这一刻就拒绝。</p>
     */
    public static ShopOrder create(String orderNo, long buyerUserId, long merchantId,
                                   List<OrderLine> lines, String idempotencyKey, Instant now,
                                   OrderShipment shipment, OrderCharges charges) {
        return create(orderNo, buyerUserId, merchantId, lines, idempotencyKey, now, shipment, charges, null);
    }

    public static ShopOrder create(String orderNo, long buyerUserId, long merchantId,
                                   List<OrderLine> lines, String idempotencyKey, Instant now,
                                   OrderShipment shipment, OrderCharges charges, String buyerNote) {
        if (buyerUserId <= 0) throw new IllegalArgumentException("buyerUserId must be positive");
        if (merchantId <= 0) throw new IllegalArgumentException("merchantId must be positive");
        if (shipment == null) {
            throw new BusinessException(400, "commerce.order.address_required", "下单需要收货地址");
        }
        return new ShopOrder(UNSAVED_ID, orderNo, buyerUserId, merchantId,
                normalizeKey(idempotencyKey), lines, OrderStatus.PENDING_PAYMENT, null, null, null, null,
                now, shipment, null, charges, normalizeBuyerNote(buyerNote));
    }

    /** 规范化买家备注：裁剪空白、空串转 null、超过 {@link #BUYER_NOTE_MAX_LENGTH} 字符拒绝。 */
    public static String normalizeBuyerNote(String raw) {
        if (raw == null) return null;
        String trimmed = raw.strip();
        if (trimmed.isEmpty()) return null;
        if (trimmed.length() > BUYER_NOTE_MAX_LENGTH) {
            throw new BusinessException(400, "commerce.order.buyer_note_too_long",
                    "订单备注不能超过 " + BUYER_NOTE_MAX_LENGTH + " 个字符");
        }
        return trimmed;
    }

    /**
     * 从存储重建。适配器专用：只还原既有事实。
     *
     * <p>这里刻意不强制「必须有 shipment」：V57 之前建立的订单本来就没有发货记录，
     * 把它们变成读不出来的行只会让历史订单页 500。这类订单在 {@link #ship} 时会被明确拒绝，
     * 而不是在读取时炸。</p>
     */
    public static ShopOrder rehydrate(long id, String orderNo, long buyerUserId, long merchantId,
                                      String idempotencyKey, List<OrderLine> lines,
                                      OrderStatus status, PaymentMethod paymentMethod, Instant paidAt,
                                      Instant cancelledAt, String cancelReason, Instant createdAt,
                                      OrderShipment shipment, Instant settledAt, OrderCharges charges) {
        return rehydrate(id, orderNo, buyerUserId, merchantId, idempotencyKey, lines,
                status, paymentMethod, paidAt, cancelledAt, cancelReason, createdAt, shipment, settledAt, charges,
                true, null);
    }

    /** 已在外部结算体系处理的订单仍是普通订单，但不能再次向本平台商户钱包结算。 */
    public static ShopOrder rehydrate(long id, String orderNo, long buyerUserId, long merchantId,
                                      String idempotencyKey, List<OrderLine> lines,
                                      OrderStatus status, PaymentMethod paymentMethod, Instant paidAt,
                                      Instant cancelledAt, String cancelReason, Instant createdAt,
                                      OrderShipment shipment, Instant settledAt, OrderCharges charges,
                                      boolean automaticSettlement) {
        return rehydrate(id, orderNo, buyerUserId, merchantId, idempotencyKey, lines, status,
                paymentMethod, paidAt, cancelledAt, cancelReason, createdAt, shipment, settledAt, charges,
                automaticSettlement, null);
    }

    public static ShopOrder rehydrate(long id, String orderNo, long buyerUserId, long merchantId,
                                      String idempotencyKey, List<OrderLine> lines,
                                      OrderStatus status, PaymentMethod paymentMethod, Instant paidAt,
                                      Instant cancelledAt, String cancelReason, Instant createdAt,
                                      OrderShipment shipment, Instant settledAt, OrderCharges charges,
                                      boolean automaticSettlement, String buyerNote) {
        if (id <= 0) throw new IllegalArgumentException("rehydrated order needs a persisted id");
        ShopOrder order = new ShopOrder(id, orderNo, buyerUserId, merchantId, idempotencyKey, lines,
                status, paymentMethod, paidAt, cancelledAt, cancelReason, createdAt, shipment, settledAt, charges,
                buyerNote);
        order.automaticSettlement = automaticSettlement;
        return order;
    }

    public boolean automaticSettlement() {
        return automaticSettlement;
    }

    /**
     * 支付完成，记下是用什么付清的。仅待支付可进入；重复支付/已取消都是 409 而不是静默成功。
     *
     * <p>支付方式必须与订单行的计价对得上：积分付清要求每行都有积分价，余额与现金要求每行都有现金价。
     * 调用方在扣款前就该查过这一条，这里是最后一道闸——扣了积分却按现金价入账的单没法对账。</p>
     */
    public void markPaid(PaymentMethod method, Instant now) {
        requireStatus(OrderStatus.PENDING_PAYMENT, "支付");
        requirePayableBy(method);
        this.status = OrderStatus.PAID;
        this.paymentMethod = method;
        this.paidAt = Objects.requireNonNull(now, "now");
    }

    /**
     * 这张单能不能用这种方式付：积分要求每行都有积分价，余额与现金要求每行都有现金价。
     * 混着「只能积分」与「只能现金」的行，哪种方式都结不了。
     */
    public void requirePayableBy(PaymentMethod method) {
        Objects.requireNonNull(method, "method");
        if (method == PaymentMethod.POINTS) {
            if (lines.stream().anyMatch(line -> !line.payableByPoints())) {
                throw new BusinessException(400, "commerce.order.not_payable_by_points",
                        "该订单含有不支持积分支付的商品");
            }
        } else if (lines.stream().anyMatch(line -> !line.payableByCash())) {
            throw new BusinessException(400, "commerce.order.not_payable_by_cash",
                    "该订单含有不支持现金支付的商品");
        }
    }

    /**
     * 商户发货。仅已支付的订单可进入。
     *
     * <p>状态翻转与运单落库在同一个方法里完成：分开做就会出现「状态说已发货、
     * 却查不到单号」的中间态。</p>
     */
    public void ship(String carrier, String trackingNo, String note, Instant now) {
        requireStatus(OrderStatus.PAID, "发货");
        if (shipment == null) {
            // V57 之前建立的订单没有收货信息，补不出来也发不出去，只能人工处理。
            throw new BusinessException(409, "commerce.order.shipment_missing",
                    "该订单缺少收货信息，无法发货");
        }
        shipment.ship(carrier, trackingNo, note, now);
        this.status = OrderStatus.SHIPPED;
    }

    /**
     * 确认收货。买家点击或超时自动触发，是订单的终点。
     *
     * <p>不区分「买家确认」与「系统自动确认」两种状态：对账关心的是货到了没有，
     * 至于是谁按的那一下，{@code order_event.actor_type} 里记着。</p>
     */
    public void confirmReceipt(Instant now) {
        requireStatus(OrderStatus.SHIPPED, "确认收货");
        if (shipment == null) {
            throw new IllegalStateException("shipped order without shipment record: " + id);
        }
        shipment.confirm(now);
        this.status = OrderStatus.FULFILLED;
    }

    /**
     * 取消。仅待支付可取消：已支付的钱不能直接作废，退款是另一条路径。
     * 理由必填——系统超时、买家反悔、平台处置，事后要分得清。
     */
    public void cancel(String reason, Instant now) {
        requireStatus(OrderStatus.PENDING_PAYMENT, "取消");
        if (reason == null || reason.isBlank()) {
            throw new BusinessException(400, "commerce.order.cancel_reason_required", "取消订单必须填写理由");
        }
        this.status = OrderStatus.CANCELLED;
        this.cancelledAt = Objects.requireNonNull(now, "now");
        this.cancelReason = reason.strip();
    }

    /** 当前是否还能被支付。 */
    public boolean isPendingPayment() {
        return status == OrderStatus.PENDING_PAYMENT;
    }

    /** 发货记录；只有 V57 之前的旧单为 null。 */
    public OrderShipment shipment() {
        return shipment;
    }

    /**
     * 钱已整单原路退回。付了款还没完结的单才能退：已付款、已发货，或已完成（收货后的售后期限由售后单把关）。
     *
     * @return 这张单从没发过货——调用方据此回补库存
     */
    public boolean markRefunded() {
        if (status != OrderStatus.PAID && status != OrderStatus.SHIPPED && status != OrderStatus.FULFILLED) {
            throw new BusinessException(409, "commerce.order.invalid_transition", "当前状态的订单不能退款");
        }
        if (settledAt != null) {
            throw new BusinessException(409, "commerce.order.already_settled", "订单已经结算给店铺，不能再退款");
        }
        boolean neverShipped = status == OrderStatus.PAID;
        this.status = OrderStatus.REFUNDED;
        return neverShipped;
    }

    /**
     * 结算给店铺。只有已完成的单能结算，且只结算一次；过没过售后期限、有没有进行中的售后，由调用方把关。
     */
    public void markSettled(Instant now) {
        if (!automaticSettlement) {
            throw new BusinessException(409, "commerce.order.external_settlement", "该订单的结算由外部账务处理");
        }
        requireStatus(OrderStatus.FULFILLED, "结算");
        if (settledAt != null) {
            throw new BusinessException(409, "commerce.order.already_settled", "订单已经结算");
        }
        this.settledAt = Objects.requireNonNull(now, "now");
    }

    /** 结算给店铺的时刻；还没结算时为 null。 */
    public Instant settledAt() {
        return settledAt;
    }

    private void requireStatus(OrderStatus expected, String action) {
        if (status != expected) {
            throw new BusinessException(409, "commerce.order.invalid_transition",
                    "当前状态的订单不能" + action);
        }
    }

    private static String normalizeKey(String key) {
        if (key == null) return null;
        String trimmed = key.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }

    public long id() {
        return id;
    }

    public String orderNo() {
        return orderNo;
    }

    public long buyerUserId() {
        return buyerUserId;
    }

    public long merchantId() {
        return merchantId;
    }

    public String idempotencyKey() {
        return idempotencyKey;
    }

    public OrderStatus status() {
        return status;
    }

    /** 用什么付清的；未付款时为 null。 */
    public PaymentMethod paymentMethod() {
        return paymentMethod;
    }

    /** 应付总额（现金）：商品 − 满减 + 现金运费。 */
    public BigDecimal totalAmount() {
        return totalAmount;
    }

    /** 应付总额（积分）：商品 + 积分运费。 */
    public long totalPoints() {
        return totalPoints;
    }

    /** 开单时算定的运费与满减。 */
    public OrderCharges charges() {
        return charges;
    }

    /** 现金运费：用余额或在线支付付清时，总额里有这么多是运费。 */
    public BigDecimal shippingAmount() {
        return charges.shippingAmount();
    }

    /** 积分运费：用积分付清时，总额里有这么多是运费。 */
    public long shippingPoints() {
        return charges.shippingPoints();
    }

    /** 满减：用余额或在线支付付清时减掉的钱。 */
    public BigDecimal discountAmount() {
        return charges.discountAmount();
    }

    public Instant paidAt() {
        return paidAt;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant cancelledAt() {
        return cancelledAt;
    }

    public String cancelReason() {
        return cancelReason;
    }

    /** 买家在结算时为该商户填写的可选备注；未填写时为 null。 */
    public String buyerNote() {
        return buyerNote;
    }

    /** 只读视图：行的增删在结算时就定了，订单生命周期内不再变。 */
    public List<OrderLine> lines() {
        return lines;
    }
}
