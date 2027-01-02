package com.eypasoft.euframe.commerce.aftersale.application;

import com.eypasoft.euframe.commerce.aftersale.application.port.out.AfterSaleEvidenceMediaPort;
import com.eypasoft.euframe.commerce.aftersale.application.port.out.AfterSaleEvidenceMediaPort.EvidenceAssetMetadata;
import com.eypasoft.euframe.commerce.aftersale.application.port.out.AfterSalePersistencePort;
import com.eypasoft.euframe.commerce.aftersale.application.port.out.AfterSalePersistencePort.AfterSaleEventRecord;
import com.eypasoft.euframe.commerce.aftersale.application.port.out.RefundPersistencePort;
import com.eypasoft.euframe.commerce.aftersale.domain.AfterSale;
import com.eypasoft.euframe.commerce.aftersale.domain.Refund;
import com.eypasoft.euframe.commerce.aftersale.domain.ReturnDestination;
import com.eypasoft.euframe.commerce.application.port.in.AfterSaleDetail;
import com.eypasoft.euframe.commerce.application.port.in.AfterSaleEventView;
import com.eypasoft.euframe.commerce.application.port.in.AfterSaleEvidenceView;
import com.eypasoft.euframe.commerce.application.port.in.AfterSaleView;
import com.eypasoft.euframe.commerce.application.port.in.RefundView;
import com.eypasoft.euframe.commerce.domain.PaymentMethod;
import com.eypasoft.euframe.commerce.merchant.application.MerchantDirectory;
import com.eypasoft.euframe.commerce.merchant.application.MerchantSummary;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderPersistencePort;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderPersistencePort.OrderHeader;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.commerce.payment.application.port.out.PaymentAttemptPersistencePort;
import com.eypasoft.euframe.commerce.payment.domain.PaymentAttempt;
import com.eypasoft.euframe.common.model.PageResult;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 组装买家、商户和平台共用的售后、退款投影。
 *
 * <p>订单号、商户和支付信息从各自事实来源读取；列表按当前页批量加载，避免逐条查询。</p>
 */
@Component
class AfterSaleViewAssembler {

    private final AfterSalePersistencePort afterSales;
    private final RefundPersistencePort refunds;
    private final OrderPersistencePort orders;
    private final PaymentAttemptPersistencePort attempts;
    private final MerchantDirectory merchants;
    private final AfterSaleEvidenceMediaPort evidenceMedia;

    @Autowired
    AfterSaleViewAssembler(AfterSalePersistencePort afterSales, RefundPersistencePort refunds, OrderPersistencePort orders,
                           PaymentAttemptPersistencePort attempts, MerchantDirectory merchants,
                           AfterSaleEvidenceMediaPort evidenceMedia) {
        this.afterSales = afterSales;
        this.refunds = refunds;
        this.orders = orders;
        this.attempts = attempts;
        this.merchants = merchants;
        this.evidenceMedia = evidenceMedia;
    }

    AfterSaleViewAssembler(AfterSalePersistencePort afterSales, RefundPersistencePort refunds, OrderPersistencePort orders,
                           PaymentAttemptPersistencePort attempts, MerchantDirectory merchants) {
        this(afterSales, refunds, orders, attempts, merchants, null);
    }

    AfterSaleView view(AfterSale sale, ShopOrder order) {
        return toView(sale, OrderHeader.from(order), merchants.summaryOf(order.merchantId()).orElse(null));
    }

    List<AfterSaleView> views(List<AfterSale> sales) {
        if (sales.isEmpty()) return List.of();
        Map<Long, OrderHeader> ordersById = orders.findHeadersByIds(
                sales.stream().map(AfterSale::orderId).distinct().toList());
        Map<Long, MerchantSummary> shops = merchants.summariesOf(
                ordersById.values().stream().map(OrderHeader::merchantId).distinct().toList());
        return sales.stream().map(sale -> {
            OrderHeader order = requireOrder(ordersById, sale.orderId());
            return toView(sale, order, shops.get(order.merchantId()));
        }).toList();
    }

    PageResult<AfterSaleView> page(PageResult<AfterSale> page) {
        Map<Long, AfterSaleView> byId = views(page.content()).stream()
                .collect(Collectors.toMap(AfterSaleView::id, Function.identity()));
        return page.map(sale -> byId.get(sale.id()));
    }

    /** 详情：售后本身、每一步的留痕（先发生的在前，含各自附带的有序私有凭证）、发起过的退款（新的在前）。 */
    AfterSaleDetail detail(AfterSale sale, ShopOrder order) {
        List<AfterSaleEventRecord> records = afterSales.findEvents(sale.id());
        List<Long> allAssetIds = records.stream()
                .flatMap(event -> event.evidenceAssetIds().stream())
                .distinct()
                .toList();
        Map<Long, EvidenceAssetMetadata> metadataById = allAssetIds.isEmpty() || evidenceMedia == null
                ? Map.of()
                : evidenceMedia.findMetadataByIds(allAssetIds);
        List<AfterSaleEventView> timeline = records.stream()
                .map(event -> new AfterSaleEventView(
                        event.from(),
                        event.to(),
                        event.actor().name(),
                        event.actorId(),
                        event.note(),
                        event.refundProgress(),
                        event.createdAt(),
                        event.evidenceAssetIds().stream()
                                .map(assetId -> toEvidenceView(assetId, metadataById.get(assetId)))
                                .toList()))
                .toList();
        return new AfterSaleDetail(
                view(sale, order),
                timeline,
                refundViews(refunds.findByAfterSale(sale.id()), Map.of(order.id(), order.orderNo())));
    }

    private static AfterSaleEvidenceView toEvidenceView(long assetId, EvidenceAssetMetadata meta) {
        if (meta == null) {
            return new AfterSaleEvidenceView(assetId, EvidenceAssetMetadata.contentUrl(assetId), null, 0L, null, null);
        }
        return new AfterSaleEvidenceView(meta.assetId(), meta.url(), meta.mimeType(), meta.byteSize(),
                meta.width(), meta.height());
    }

    List<RefundView> refundViews(List<Refund> list) {
        if (list.isEmpty()) return List.of();
        Map<Long, String> orderNos = orders.findOrderNosByIds(
                list.stream().map(Refund::orderId).distinct().toList());
        return refundViews(list, orderNos);
    }

    private List<RefundView> refundViews(List<Refund> list, Map<Long, String> orderNosById) {
        if (list.isEmpty()) return List.of();
        Map<Long, PaymentAttempt> receipts = attempts.findAllByIds(
                        list.stream().map(Refund::paymentAttemptId).filter(Objects::nonNull).distinct().toList())
                .stream().collect(Collectors.toMap(PaymentAttempt::id, Function.identity()));
        return list.stream().map(refund -> toView(refund, requireOrderNo(orderNosById, refund.orderId()),
                refund.paymentAttemptId() == null ? null : receipts.get(refund.paymentAttemptId()))).toList();
    }

    PageResult<RefundView> refundPage(PageResult<Refund> page) {
        Map<Long, RefundView> byId = refundViews(page.content()).stream()
                .collect(Collectors.toMap(RefundView::id, Function.identity()));
        return page.map(refund -> byId.get(refund.id()));
    }

    RefundView refundView(Refund refund) {
        return refundViews(List.of(refund)).getFirst();
    }

    /** 售后单与退款都有外键指向订单（ON DELETE RESTRICT），订单查不到只能是数据坏了。 */
    private static OrderHeader requireOrder(Map<Long, OrderHeader> ordersById, long orderId) {
        OrderHeader order = ordersById.get(orderId);
        if (order == null) throw new IllegalStateException("order disappeared under after-sale data: " + orderId);
        return order;
    }

    private static String requireOrderNo(Map<Long, String> orderNosById, long orderId) {
        String orderNo = orderNosById.get(orderId);
        if (orderNo == null) throw new IllegalStateException("order disappeared under after-sale data: " + orderId);
        return orderNo;
    }

    /** 整单原路退：积分付的退积分，余额与现金付的退钱。 */
    private static AfterSaleView toView(AfterSale sale, OrderHeader order, MerchantSummary shop) {
        boolean byPoints = order.paymentMethod() == PaymentMethod.POINTS;
        ReturnDestination returnTo = sale.returnDestination();
        return new AfterSaleView(
                sale.id(),
                order.id(),
                order.orderNo(),
                order.buyerUserId(),
                order.merchantId(),
                shop == null ? null : shop.displayName(),
                sale.type(),
                sale.status(),
                sale.reason(),
                sale.resolutionNote(),
                sale.dueAt(),
                returnTo == null ? null : returnTo.receiverName(),
                returnTo == null ? null : returnTo.receiverPhone(),
                returnTo == null ? null : returnTo.address(),
                sale.returnCarrier(),
                sale.returnTrackingNo(),
                sale.returnShippedAt(),
                order.paymentMethod(),
                byPoints ? null : order.totalAmount(),
                byPoints ? order.totalPoints() : 0L,
                sale.createdAt(),
                sale.closedAt());
    }

    private static RefundView toView(Refund refund, String orderNo, PaymentAttempt receipt) {
        return new RefundView(
                refund.id(),
                refund.refundNo(),
                refund.orderId(),
                orderNo,
                refund.afterSaleId(),
                receipt == null ? null : receipt.payNo(),
                receipt == null ? null : receipt.channelTradeNo(),
                refund.method(),
                refund.amount(),
                refund.points(),
                refund.status(),
                refund.failureReason(),
                refund.createdAt(),
                refund.finishedAt());
    }
}
