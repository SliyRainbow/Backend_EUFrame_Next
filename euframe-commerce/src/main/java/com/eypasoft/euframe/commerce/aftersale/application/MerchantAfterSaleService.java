package com.eypasoft.euframe.commerce.aftersale.application;

import com.eypasoft.euframe.commerce.aftersale.application.AfterSaleWorkflow.Advanced;
import com.eypasoft.euframe.commerce.aftersale.application.AfterSaleWorkflow.Step;
import com.eypasoft.euframe.commerce.aftersale.application.port.out.AfterSalePersistencePort;
import com.eypasoft.euframe.commerce.aftersale.domain.AfterSale;
import com.eypasoft.euframe.commerce.aftersale.domain.ReturnDestination;
import com.eypasoft.euframe.commerce.application.port.in.AfterSaleDetail;
import com.eypasoft.euframe.commerce.application.port.in.AfterSaleView;
import com.eypasoft.euframe.commerce.domain.AfterSaleStatus;
import com.eypasoft.euframe.commerce.domain.AfterSaleType;
import com.eypasoft.euframe.commerce.merchant.application.MerchantWorkspaceService;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderPersistencePort;
import com.eypasoft.euframe.commerce.order.domain.OrderActor;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 店主处理本店的售后：同意、拒绝、确认收到退货，以及查看。
 *
 * <p>与订单一样不接受 merchantId 入参，哪家店由登录者决定；不是本店的售后是 404。
 * 被平台暂停的店仍要答复售后（买家的钱在等着），关闭的店不能——它的售后到期后按规则推进。</p>
 */
@Service
public class MerchantAfterSaleService {

    private final AfterSalePersistencePort afterSales;
    private final OrderPersistencePort orders;
    private final MerchantWorkspaceService workspace;
    private final AfterSaleWorkflow workflow;
    private final AfterSaleViewAssembler views;

    MerchantAfterSaleService(AfterSalePersistencePort afterSales, OrderPersistencePort orders,
                             MerchantWorkspaceService workspace, AfterSaleWorkflow workflow,
                             AfterSaleViewAssembler views) {
        this.afterSales = afterSales;
        this.orders = orders;
        this.workspace = workspace;
        this.workflow = workflow;
        this.views = views;
    }

    /** 本店的售后，新的在前；status 为 null 时不过滤（待答复的是 REQUESTED）。 */
    @Transactional(readOnly = true)
    public PageResult<AfterSaleView> list(long userId, AfterSaleStatus status, PageWindow window) {
        long merchantId = workspace.requireMerchant(userId).id();
        return views.page(afterSales.findByMerchant(merchantId, status, window));
    }

    @Transactional(readOnly = true)
    public AfterSaleDetail get(long userId, long afterSaleId) {
        long merchantId = workspace.requireMerchant(userId).id();
        AfterSale sale = afterSales.findById(afterSaleId).orElseThrow(AfterSaleWorkflow::notFound);
        ShopOrder order = orders.findById(sale.orderId())
                .filter(candidate -> candidate.merchantId() == merchantId)
                .orElseThrow(AfterSaleWorkflow::notFound);
        return views.detail(sale, order);
    }

    /** 本店某张订单的售后，新的在前。 */
    @Transactional(readOnly = true)
    public List<AfterSaleView> ofOrder(long userId, long orderId) {
        long merchantId = workspace.requireMerchant(userId).id();
        orders.findById(orderId)
                .filter(candidate -> candidate.merchantId() == merchantId)
                .orElseThrow(() -> new BusinessException(404, "commerce.order.not_found", "订单不存在"));
        return views.views(afterSales.findByOrder(orderId));
    }

    /**
     * 同意：仅退款当场原路退款，退货退款告诉买家寄到哪、等他寄回。
     * 退货退款必须先在店铺设置里填好退货地址——店主亲手同意，不能变成「不必寄回」。
     */
    public AfterSaleView approve(long userId, long afterSaleId) {
        return advance(userId, afterSaleId, (sale, order, now) -> {
            ReturnDestination returnTo = workflow.returnDestinationOf(order);
            if (sale.type() == AfterSaleType.RETURN_AND_REFUND && returnTo == null) {
                throw new BusinessException(409, "commerce.after_sale.return_address_missing",
                        "请先在店铺设置里填写退货地址，买家才知道寄到哪里");
            }
            sale.approve(now, returnTo);
            return null;
        });
    }

    /** 拒绝：原因写给买家，买家可以在期限内申请平台介入。 */
    public AfterSaleView reject(long userId, long afterSaleId, String note) {
        return reject(userId, afterSaleId, note, List.of());
    }

    /** 拒绝：原因写给买家，可选附带商户反证图片。 */
    public AfterSaleView reject(long userId, long afterSaleId, String note, List<Long> evidenceAssetIds) {
        return advance(userId, afterSaleId, (sale, order, now) -> {
            sale.reject(note, now);
            return sale.resolutionNote();
        }, evidenceAssetIds);
    }

    /** 确认收到退货：随即原路退款。 */
    public AfterSaleView receiveReturn(long userId, long afterSaleId) {
        return advance(userId, afterSaleId, (sale, order, now) -> {
            sale.receiveReturn();
            return null;
        });
    }

    private AfterSaleView advance(long userId, long afterSaleId, Step step) {
        return advance(userId, afterSaleId, step, List.of());
    }

    private AfterSaleView advance(long userId, long afterSaleId, Step step, List<Long> evidenceAssetIds) {
        long merchantId = workspace.requireFulfillingMerchant(userId).id();
        Advanced done = workflow.advance(afterSaleId, order -> order.merchantId() == merchantId,
                OrderActor.MERCHANT, userId, step, evidenceAssetIds);
        return views.view(done.afterSale(), done.order());
    }
}
