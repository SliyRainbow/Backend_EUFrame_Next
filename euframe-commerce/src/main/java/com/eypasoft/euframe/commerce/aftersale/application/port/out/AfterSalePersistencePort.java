package com.eypasoft.euframe.commerce.aftersale.application.port.out;

import com.eypasoft.euframe.commerce.aftersale.domain.AfterSale;
import com.eypasoft.euframe.commerce.domain.AfterSaleStatus;
import com.eypasoft.euframe.commerce.domain.RefundProgress;
import com.eypasoft.euframe.commerce.order.domain.OrderActor;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * 售后单的持久化出站端口。
 *
 * <p>改售后单的事务一律先锁订单行、再锁售后单（{@link #findByIdForUpdate}），与支付、取消、发货同一个锁顺序。</p>
 */
public interface AfterSalePersistencePort {

    /** 新建或更新。新建撞 {@code uk_after_sale_order_open} 说明这张单已有进行中的售后。 */
    AfterSale save(AfterSale afterSale);

    Optional<AfterSale> findById(long afterSaleId);

    Optional<AfterSale> findByIdForUpdate(long afterSaleId);

    /** 这张单的售后，新的在前。 */
    List<AfterSale> findByOrder(long orderId);

    /** 这张单进行中的售后（至多一个，{@code uk_after_sale_order_open}）。 */
    Optional<AfterSale> findOpenByOrder(long orderId);

    /** 买家的售后，新的在前。 */
    PageResult<AfterSale> findByBuyer(long buyerUserId, PageWindow window);

    /** 店铺的售后，新的在前；status 为 null 时不过滤。 */
    PageResult<AfterSale> findByMerchant(long merchantId, AfterSaleStatus status, PageWindow window);

    /** 平台：按状态（比如等裁定的 ESCALATED），新的在前；status 为 null 时不过滤。 */
    PageResult<AfterSale> findByStatus(AfterSaleStatus status, PageWindow window);

    /** 平台：按状态统计售后单数量；status 为 null 时统计全部。 */
    long countByStatus(AfterSaleStatus status);

    /** 当前这一步已过期限、等系统推进的，先到期的在前。走 {@code idx_after_sale_due}。 */
    List<AfterSale> findOverdue(Instant now, int limit);

    /** 换了状态的一步（无凭证附件）。 */
    default void appendEvent(long afterSaleId, AfterSaleStatus from, AfterSaleStatus to, OrderActor actor, Long actorId,
                             String note) {
        appendEvent(afterSaleId, from, to, actor, actorId, note, List.of());
    }

    /** 换了状态的一步，并按顺序绑定私有凭证图片。 */
    void appendEvent(long afterSaleId, AfterSaleStatus from, AfterSaleStatus to, OrderActor actor, Long actorId,
                     String note, List<Long> evidenceAssetIds);

    /** 退款中途的一步：状态不变（退款中 → 退款中），记下是哪种进展。 */
    void appendRefundProgress(long afterSaleId, RefundProgress progress, OrderActor actor, Long actorId, String note);

    /** 售后的每一步，先发生的在前。 */
    List<AfterSaleEventRecord> findEvents(long afterSaleId);

    /**
     * 留痕的只读形态。from 为 null 是申请本身。
     *
     * @param refundProgress   退款中途的进展；换了状态的记录为 null
     * @param evidenceAssetIds 本步附带的凭证图片资产编号（按 sort_order 排序）
     */
    record AfterSaleEventRecord(AfterSaleStatus from, AfterSaleStatus to, OrderActor actor, Long actorId, String note,
                                RefundProgress refundProgress, Instant createdAt, List<Long> evidenceAssetIds) {
        public AfterSaleEventRecord {
            evidenceAssetIds = evidenceAssetIds == null ? List.of() : List.copyOf(evidenceAssetIds);
        }

        public AfterSaleEventRecord(AfterSaleStatus from, AfterSaleStatus to, OrderActor actor, Long actorId,
                                    String note, RefundProgress refundProgress, Instant createdAt) {
            this(from, to, actor, actorId, note, refundProgress, createdAt, List.of());
        }
    }
}
