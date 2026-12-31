package com.eypasoft.euframe.commerce.application.port.in;

import com.eypasoft.euframe.commerce.domain.AfterSaleStatus;
import com.eypasoft.euframe.commerce.domain.RefundStatus;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;

import java.util.List;

/**
 * 平台对售后与退款的处置：裁定买家申请介入的售后，处理没退成、或不知道退没退成的退款，
 * 以及把收到了却没能入账的现金退回去。
 *
 * <p>与其它后台用例同一约定：处置人由调用方传入，权限由 Web 层把关，本接口只负责业务规则。</p>
 */
public interface ArbitrateAfterSaleUseCase {

    /** 售后单，新的在前；status 为 null 时不过滤（平台介入的待办是 ESCALATED）。 */
    PageResult<AfterSaleView> list(AfterSaleStatus status, PageWindow window);

    /** 按状态统计售后单数量（status 为 null 时统计全部），不装配订单与商户视图。 */
    long count(AfterSaleStatus status);

    AfterSaleDetail get(long afterSaleId);

    /** 一张订单的售后，新的在前。后台订单详情用。 */
    List<AfterSaleView> ofOrder(long orderId);

    /** 一张订单的退款（售后退款与退回没能入账的现金），新的在前。后台订单详情用。 */
    List<RefundView> refundsOfOrder(long orderId);

    /** 支持买家：与店主同意同一条路，仅退款当场退款，退货退款先等买家寄回。 */
    AfterSaleView uphold(long afterSaleId, long adminUserId, String note);

    /** 驳回：售后关闭，理由写给买家。 */
    AfterSaleView deny(long afterSaleId, long adminUserId, String note);

    /** 售后的退款失败了（通道拒绝、未配置）：修好原因后重新发起一笔。 */
    AfterSaleView retryRefund(long afterSaleId, long adminUserId);

    /** 待人工处理的退款：FAILED（钱没动，可修好原因后重退）与 UNKNOWN（结果不明，要到通道后台核对），先到的在前。 */
    PageResult<RefundView> refunds(RefundStatus status, PageWindow window);

    /** 按状态统计退款记录数量，不装配订单、商户或支付尝试视图。 */
    long countRefunds(RefundStatus status);

    /**
     * 人工核对的结论。到通道后台看过：退了（或已在通道后台手工退掉）就记已退，售后与订单随之办结；
     * 确实没退就记失败，之后可以重新发起。
     *
     * @param note 核对了什么、结论的依据，必填
     */
    RefundView resolveRefund(long refundId, long adminUserId, boolean refunded, String note);

    /**
     * 退回一笔收到了、却没能入账的现金（订单已取消或已用别的方式付清时到账的钱）。
     * 系统会自动退回这类款项；这里是自动退款失败、核对清楚之后的手动重退。
     */
    RefundView refundUnappliedCash(String payNo, long adminUserId);
}
