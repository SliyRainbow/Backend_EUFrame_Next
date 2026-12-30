package com.eypasoft.euframe.commerce.aftersale.application;

import com.eypasoft.euframe.commerce.aftersale.application.AfterSaleWorkflow.Advanced;
import com.eypasoft.euframe.commerce.aftersale.application.port.out.AfterSalePersistencePort;
import com.eypasoft.euframe.commerce.aftersale.application.port.out.RefundPersistencePort;
import com.eypasoft.euframe.commerce.aftersale.domain.AfterSale;
import com.eypasoft.euframe.commerce.application.port.in.AfterSaleDetail;
import com.eypasoft.euframe.commerce.application.port.in.AfterSaleView;
import com.eypasoft.euframe.commerce.application.port.in.ArbitrateAfterSaleUseCase;
import com.eypasoft.euframe.commerce.application.port.in.RefundView;
import com.eypasoft.euframe.commerce.domain.AfterSaleStatus;
import com.eypasoft.euframe.commerce.domain.RefundStatus;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderPersistencePort;
import com.eypasoft.euframe.commerce.order.domain.OrderActor;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;

/**
 * 平台对售后与退款的处置（{@link ArbitrateAfterSaleUseCase}）。
 *
 * <p>改东西的方法不开事务：裁定与重退可能要调通道退款，那一步必须在事务提交之后，
 * 事务由 {@link AfterSaleWorkflow} 与 {@link RefundExecutor} 各自掌握。</p>
 */
@Service
public class AfterSaleArbitrationService implements ArbitrateAfterSaleUseCase {

    private final AfterSalePersistencePort afterSales;
    private final RefundPersistencePort refunds;
    private final OrderPersistencePort orders;
    private final AfterSaleWorkflow workflow;
    private final RefundExecutor executor;
    private final AfterSaleViewAssembler views;

    AfterSaleArbitrationService(AfterSalePersistencePort afterSales, RefundPersistencePort refunds, OrderPersistencePort orders,
                                AfterSaleWorkflow workflow, RefundExecutor executor, AfterSaleViewAssembler views) {
        this.afterSales = afterSales;
        this.refunds = refunds;
        this.orders = orders;
        this.workflow = workflow;
        this.executor = executor;
        this.views = views;
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<AfterSaleView> list(AfterSaleStatus status, PageWindow window) {
        return views.page(afterSales.findByStatus(status, window));
    }

    @Override
    @Transactional(readOnly = true)
    public long count(AfterSaleStatus status) {
        return afterSales.countByStatus(status);
    }

    @Override
    @Transactional(readOnly = true)
    public AfterSaleDetail get(long afterSaleId) {
        AfterSale sale = afterSales.findById(afterSaleId).orElseThrow(AfterSaleWorkflow::notFound);
        return views.detail(sale, orderOf(sale));
    }

    @Override
    @Transactional(readOnly = true)
    public List<AfterSaleView> ofOrder(long orderId) {
        return views.views(afterSales.findByOrder(orderId));
    }

    @Override
    @Transactional(readOnly = true)
    public List<RefundView> refundsOfOrder(long orderId) {
        return views.refundViews(refunds.findByOrder(orderId));
    }

    @Override
    public AfterSaleView uphold(long afterSaleId, long adminUserId, String note) {
        String remark = note == null || note.isBlank() ? null : note.strip();
        return view(workflow.advance(afterSaleId, order -> true, OrderActor.ADMIN, adminUserId,
                (sale, order, now) -> {
                    boolean closed = workflow.isMerchantClosed(order);
                    sale.uphold(now, closed ? null : workflow.returnDestinationOf(order), closed);
                    return AfterSaleWorkflow.grantNote(sale, remark);
                }));
    }

    @Override
    public AfterSaleView deny(long afterSaleId, long adminUserId, String note) {
        return view(workflow.advance(afterSaleId, order -> true, OrderActor.ADMIN, adminUserId,
                (sale, order, now) -> {
                    sale.deny(note, now);
                    return sale.resolutionNote();
                }));
    }

    @Override
    public AfterSaleView retryRefund(long afterSaleId, long adminUserId) {
        executor.retry(afterSaleId, adminUserId);
        AfterSale sale = afterSales.findById(afterSaleId).orElseThrow(AfterSaleWorkflow::notFound);
        return views.view(sale, orderOf(sale));
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<RefundView> refunds(RefundStatus status, PageWindow window) {
        return views.refundPage(refunds.findByStatus(Objects.requireNonNull(status, "status"), window));
    }

    @Override
    @Transactional(readOnly = true)
    public long countRefunds(RefundStatus status) {
        return refunds.countByStatus(Objects.requireNonNull(status, "status"));
    }

    @Override
    public RefundView resolveRefund(long refundId, long adminUserId, boolean refunded, String note) {
        return views.refundView(executor.resolve(refundId, refunded, note, adminUserId));
    }

    @Override
    public RefundView refundUnappliedCash(String payNo, long adminUserId) {
        return views.refundView(executor.returnUnapplied(payNo, OrderActor.ADMIN, adminUserId));
    }

    private AfterSaleView view(Advanced done) {
        return views.view(done.afterSale(), done.order());
    }

    private ShopOrder orderOf(AfterSale sale) {
        return orders.findById(sale.orderId()).orElseThrow(() ->
                new IllegalStateException("order disappeared under after-sale " + sale.id()));
    }
}
