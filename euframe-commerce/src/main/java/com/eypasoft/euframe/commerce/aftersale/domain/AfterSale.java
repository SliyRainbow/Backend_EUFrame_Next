package com.eypasoft.euframe.commerce.aftersale.domain;

import com.eypasoft.euframe.commerce.domain.AfterSaleStatus;
import com.eypasoft.euframe.commerce.domain.AfterSaleType;
import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.common.exception.BusinessException;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Objects;

import static com.eypasoft.euframe.commerce.domain.AfterSaleStatus.AWAITING_RETURN;
import static com.eypasoft.euframe.commerce.domain.AfterSaleStatus.CLOSED;
import static com.eypasoft.euframe.commerce.domain.AfterSaleStatus.ESCALATED;
import static com.eypasoft.euframe.commerce.domain.AfterSaleStatus.REFUNDED;
import static com.eypasoft.euframe.commerce.domain.AfterSaleStatus.REFUNDING;
import static com.eypasoft.euframe.commerce.domain.AfterSaleStatus.REJECTED;
import static com.eypasoft.euframe.commerce.domain.AfterSaleStatus.REQUESTED;
import static com.eypasoft.euframe.commerce.domain.AfterSaleStatus.RETURN_SHIPPED;
import static com.eypasoft.euframe.commerce.domain.AfterSaleStatus.WITHDRAWN;

/**
 * 已付款订单的整单售后请求，状态转换遵循 {@link AfterSaleStatus}。
 *
 * <p>待处理步骤通过 {@link #dueAt()} 和 {@link #expire} 管理期限；进入
 * {@link AfterSaleStatus#REFUNDING} 后由应用层退款，成功后调用 {@link #refunded}。</p>
 *
 * <p>退货目的地使用 {@link ReturnDestination} 快照。自动或平台同意时缺少退货地址则直接退款；
 * 商户主动同意退货时须先提供有效地址。</p>
 */
public final class AfterSale {

    /** 店主答复的期限：过了视为同意。 */
    public static final Duration MERCHANT_ANSWER_WINDOW = Duration.ofHours(48);
    /** 被拒后买家申请平台介入的期限：过了售后关闭。 */
    public static final Duration ESCALATION_WINDOW = Duration.ofDays(7);
    /** 同意退货后买家寄回的期限：过了售后关闭。 */
    public static final Duration RETURN_SHIPPING_WINDOW = Duration.ofDays(7);
    /** 买家寄回后店主确认收到的期限：过了视为收到，照常退款。 */
    public static final Duration RETURN_RECEIPT_WINDOW = Duration.ofDays(10);
    /** 确认收货之后还能申请售后的期限。 */
    public static final Duration AFTER_RECEIPT_WINDOW = Duration.ofDays(7);

    public static final int TEXT_MAX_LENGTH = 500;
    public static final long UNSAVED_ID = 0L;

    private final long id;
    private final long orderId;
    private final AfterSaleType type;
    private final String reason;
    private final Instant createdAt;
    private AfterSaleStatus status;
    private String resolutionNote;
    private Instant dueAt;
    private ReturnDestination returnDestination;
    private String returnCarrier;
    private String returnTrackingNo;
    private Instant returnShippedAt;
    private Instant closedAt;

    private AfterSale(long id, long orderId, AfterSaleType type, AfterSaleStatus status, String reason,
                      String resolutionNote, Instant dueAt, ReturnDestination returnDestination,
                      String returnCarrier, String returnTrackingNo, Instant returnShippedAt, Instant createdAt,
                      Instant closedAt) {
        this.id = id;
        this.orderId = orderId;
        this.type = Objects.requireNonNull(type, "type");
        this.status = Objects.requireNonNull(status, "status");
        this.reason = reason;
        this.resolutionNote = resolutionNote;
        this.dueAt = dueAt;
        this.returnDestination = returnDestination;
        this.returnCarrier = returnCarrier;
        this.returnTrackingNo = returnTrackingNo;
        this.returnShippedAt = returnShippedAt;
        this.createdAt = createdAt;
        this.closedAt = closedAt;
    }

    /**
     * 买家申请。能不能申请、能申请哪一种，看订单走到哪一步：
     * 还没发货的只能仅退款；发了货的两种都行；确认收货后 {@link #AFTER_RECEIPT_WINDOW} 之内两种都行。
     *
     * @param receiptConfirmedAt 订单确认收货的时刻；还没确认时为 null
     */
    public static AfterSale request(long orderId, OrderStatus orderStatus, Instant receiptConfirmedAt,
                                    AfterSaleType type, String reason, Instant now) {
        Objects.requireNonNull(type, "type");
        switch (orderStatus) {
            case PAID -> {
                if (type != AfterSaleType.REFUND_ONLY) {
                    throw new BusinessException(400, "commerce.after_sale.not_shipped",
                            "订单还没发货，只能申请仅退款");
                }
            }
            case SHIPPED -> { }
            case FULFILLED -> {
                if (receiptConfirmedAt == null || now.isAfter(receiptConfirmedAt.plus(AFTER_RECEIPT_WINDOW))) {
                    throw new BusinessException(409, "commerce.after_sale.window_passed",
                            "已超过售后期限（确认收货后 " + AFTER_RECEIPT_WINDOW.toDays() + " 天内）");
                }
            }
            default -> throw new BusinessException(409, "commerce.after_sale.order_not_eligible",
                    "当前状态的订单不能申请售后");
        }
        return new AfterSale(UNSAVED_ID, orderId, type, REQUESTED,
                requireText(reason, "commerce.after_sale.reason_required", "请写明申请售后的原因"),
                null, now.plus(MERCHANT_ANSWER_WINDOW), null, null, null, null, now, null);
    }

    /** 从存储重建。适配器专用。 */
    public static AfterSale rehydrate(long id, long orderId, AfterSaleType type, AfterSaleStatus status,
                                      String reason, String resolutionNote, Instant dueAt,
                                      ReturnDestination returnDestination, String returnCarrier,
                                      String returnTrackingNo, Instant returnShippedAt, Instant createdAt,
                                      Instant closedAt) {
        if (id <= 0) throw new IllegalArgumentException("rehydrated after-sale needs a persisted id");
        return new AfterSale(id, orderId, type, status, reason, resolutionNote, dueAt, returnDestination,
                returnCarrier, returnTrackingNo, returnShippedAt, createdAt, closedAt);
    }

    // ------------------------------------------------------------------
    // 迁移
    // ------------------------------------------------------------------

    /**
     * 店主同意。已经交给平台的（ESCALATED）由平台裁定，店主不能再改口。
     *
     * @param returnTo 店铺的退货地址；退货退款时由应用层保证不为 null（店主手动同意必须先填好地址）
     */
    public void approve(Instant now, ReturnDestination returnTo) {
        requireStatus("同意", REQUESTED);
        grant(now, returnTo);
    }

    /**
     * 平台裁定支持买家：常规状态下要求已进入 {@code ESCALATED}；
     * 若所属店铺已永久关停（{@code merchantClosed == true}），允许对任意未结售后直接裁定支持并免退货退款。
     *
     * @param returnTo       店铺的退货地址；店铺未设或已关停时为 {@code null}，退货退款随之直接进入退款
     * @param merchantClosed 所属店铺是否已永久关停
     */
    public void uphold(Instant now, ReturnDestination returnTo, boolean merchantClosed) {
        if (merchantClosed) {
            if (!isOpen() || status == REFUNDING) {
                throw new BusinessException(409, "commerce.after_sale.invalid_transition",
                        "当前状态的售后不能裁定支持");
            }
            grant(now, null);
            return;
        }
        requireStatus("裁定支持", ESCALATED);
        grant(now, returnTo);
    }

    public void uphold(Instant now, ReturnDestination returnTo) {
        uphold(now, returnTo, false);
    }

    /** 店铺已永久关停时，新发起的售后自动转交平台介入处理。 */
    public void escalateForClosedMerchant() {
        if (status == REQUESTED) {
            moveTo(ESCALATED, null);
        }
    }

    /** 店主拒绝。必须写明原因，买家看得到；买家可以在期限内申请平台介入。 */
    public void reject(String note, Instant now) {
        requireStatus("拒绝", REQUESTED);
        this.resolutionNote = requireText(note, "commerce.after_sale.note_required", "拒绝售后必须写明原因");
        moveTo(REJECTED, now.plus(ESCALATION_WINDOW));
    }

    /** 买家不同意店主的拒绝，申请平台介入。 */
    public void escalate(Instant now) {
        requireStatus("申请平台介入", REJECTED);
        if (now.isAfter(dueAt)) {
            throw new BusinessException(409, "commerce.after_sale.window_passed", "已超过申请平台介入的期限");
        }
        moveTo(ESCALATED, null);
    }

    /** 平台驳回：售后关闭。驳回的理由写给买家。 */
    public void deny(String note, Instant now) {
        requireStatus("驳回", ESCALATED);
        this.resolutionNote = requireText(note, "commerce.after_sale.note_required", "驳回必须写明理由");
        close(now);
    }

    /** 买家寄回退货。 */
    public void shipReturn(String carrier, String trackingNo, Instant now) {
        requireStatus("寄回", AWAITING_RETURN);
        Objects.requireNonNull(now, "now");
        if (dueAt != null && now.isAfter(dueAt)) {
            throw new BusinessException(409, "commerce.after_sale.window_passed", "已超过寄回退货的期限");
        }
        this.returnCarrier = requireText(carrier, "commerce.after_sale.carrier_required", "请填写承运商", 40);
        this.returnTrackingNo = requireText(trackingNo, "commerce.after_sale.tracking_required", "请填写运单号", 60);
        this.returnShippedAt = now;
        moveTo(RETURN_SHIPPED, now.plus(RETURN_RECEIPT_WINDOW));
    }

    /** 店主确认收到退货（或逾期视为收到）：进入退款。 */
    public void receiveReturn() {
        requireStatus("确认收到退货", RETURN_SHIPPED);
        moveTo(REFUNDING, null);
    }

    /** 钱已原路退回。 */
    public void refunded(Instant now) {
        requireStatus("完成退款", REFUNDING);
        status = REFUNDED;
        dueAt = null;
        closedAt = Objects.requireNonNull(now, "now");
    }

    /** 买家撤回。退款开始了、或已经把货寄出去了，就撤不回了。 */
    public void withdraw(Instant now) {
        requireStatus("撤回", REQUESTED, REJECTED, ESCALATED, AWAITING_RETURN);
        status = WITHDRAWN;
        dueAt = null;
        closedAt = Objects.requireNonNull(now, "now");
    }

    /**
     * 到期推进：店主逾期未答复视为同意、被拒后逾期没申请介入就关闭、逾期没寄回就关闭、
     * 店主逾期没确认收到退货视为收到。
     *
     * @param returnTo 店铺的退货地址（视为同意时要用）；店铺没有时为 null，退货退款随之直接退款
     * @return 推进了（调用方据此留痕；推进到 REFUNDING 的要发起退款）
     */
    public boolean expire(Instant now, ReturnDestination returnTo) {
        if (dueAt == null || now.isBefore(dueAt)) return false;
        switch (status) {
            case REQUESTED -> approve(now, returnTo);
            case REJECTED -> close(now);
            case AWAITING_RETURN -> {
                this.resolutionNote = "买家未在期限内寄回退货，售后关闭";
                close(now);
            }
            case RETURN_SHIPPED -> receiveReturn();
            default -> {
                return false;
            }
        }
        return true;
    }

    // ------------------------------------------------------------------
    // 读
    // ------------------------------------------------------------------

    public boolean isOpen() {
        return status.isOpen();
    }

    /**
     * 挡着发货：买家要退款，店主还没答复、平台还没裁定，或已经在退款——这时发出去，钱退了货也到了买家手里。
     * 店主拒绝之后不挡：他拒绝就是要发货，买家仍可申请平台介入，平台裁定时看得到货已发出。
     */
    public boolean holdsShipment() {
        return isOpen() && status != REJECTED;
    }

    public long id() {
        return id;
    }

    public long orderId() {
        return orderId;
    }

    public AfterSaleType type() {
        return type;
    }

    public AfterSaleStatus status() {
        return status;
    }

    public String reason() {
        return reason;
    }

    /** 店主拒绝的原因、平台驳回的理由，或系统关闭的说明；没有时为 null。 */
    public String resolutionNote() {
        return resolutionNote;
    }

    /** 当前这一步的期限；不等人处理的状态（退款中、已办结、平台介入中）为 null。 */
    public Instant dueAt() {
        return dueAt;
    }

    /** 退货寄到哪（同意退货时的店铺地址快照）；仅退款、或还没同意时为 null。 */
    public ReturnDestination returnDestination() {
        return returnDestination;
    }

    public String returnCarrier() {
        return returnCarrier;
    }

    public String returnTrackingNo() {
        return returnTrackingNo;
    }

    public Instant returnShippedAt() {
        return returnShippedAt;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant closedAt() {
        return closedAt;
    }

    /** 仅退款直接进入退款；退货退款告诉买家寄到哪、等他寄回——店铺没有退货地址的，也直接退款。 */
    private void grant(Instant now, ReturnDestination returnTo) {
        if (type == AfterSaleType.REFUND_ONLY || returnTo == null) {
            moveTo(REFUNDING, null);
        } else {
            this.returnDestination = returnTo;
            moveTo(AWAITING_RETURN, now.plus(RETURN_SHIPPING_WINDOW));
        }
    }

    private void close(Instant now) {
        status = CLOSED;
        dueAt = null;
        closedAt = Objects.requireNonNull(now, "now");
    }

    private void moveTo(AfterSaleStatus target, Instant due) {
        status = target;
        dueAt = due;
    }

    private void requireStatus(String action, AfterSaleStatus... allowed) {
        if (Arrays.stream(allowed).noneMatch(candidate -> candidate == status)) {
            throw new BusinessException(409, "commerce.after_sale.invalid_transition", "当前状态的售后不能" + action);
        }
    }

    private static String requireText(String value, String key, String message) {
        return requireText(value, key, message, TEXT_MAX_LENGTH);
    }

    private static String requireText(String value, String key, String message, int maxLength) {
        String trimmed = value == null ? "" : value.strip();
        if (trimmed.isEmpty()) throw new BusinessException(400, key, message);
        if (trimmed.length() > maxLength) {
            throw new BusinessException(400, key, message + "（最多 " + maxLength + " 字）");
        }
        return trimmed;
    }
}
