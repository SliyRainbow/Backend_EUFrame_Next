package com.eypasoft.euframe.commerce.order.application;

import com.eypasoft.euframe.commerce.application.port.in.OrderView;
import com.eypasoft.euframe.commerce.application.port.in.BuyerOrderQuery;
import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.commerce.merchant.application.MerchantDirectory;
import com.eypasoft.euframe.commerce.merchant.application.MerchantSummary;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderPersistencePort;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.common.exception.BusinessException;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import com.eypasoft.euframe.common.service.RuntimeSettingsProvider;
import com.eypasoft.euframe.common.utils.SearchKeywords;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Collection;

/**
 * 买家订单查询。只读；不存在与无权访问都是 404（与支付/取消同一约定——
 * 订单归谁不该被枚举出来）。
 */
@Service
public class OrderQueryService implements BuyerOrderQuery {

    private final OrderPersistencePort orders;
    private final MerchantDirectory merchants;
    private final RuntimeSettingsProvider runtimeSettings;

    @Autowired
    public OrderQueryService(OrderPersistencePort orders, MerchantDirectory merchants,
                             RuntimeSettingsProvider runtimeSettings) {
        this.orders = orders;
        this.merchants = merchants;
        this.runtimeSettings = runtimeSettings;
    }

    public OrderQueryService(OrderPersistencePort orders, MerchantDirectory merchants) {
        this(orders, merchants, RuntimeSettingsProvider.DEFAULTS);
    }

    /** 我的订单列表，新单在前；支持按订单号、商品标题、规格名与店铺名模糊搜索。 */
    @Transactional(readOnly = true)
    public PageResult<OrderView> listMine(long buyerId, OrderStatus status, String keyword, PageWindow window) {
        String normalizedKeyword = SearchKeywords.normalize(keyword);
        PageResult<ShopOrder> page = orders.findByBuyer(buyerId, status, normalizedKeyword, window);
        // 一次取齐本页涉及的店铺名片，而不是每张订单查一次
        Map<Long, MerchantSummary> sellers = merchants.summariesOf(
                page.content().stream().map(ShopOrder::merchantId).distinct().toList());
        boolean allowPointsPayment = runtimeSettings.allowPointsPayment();
        return page.map(order -> OrderViews.of(order, sellers.get(order.merchantId()), allowPointsPayment));
    }

    @Override
    @Transactional(readOnly = true)
    public List<OrderView> findMineByIds(long buyerId, Collection<Long> orderIds) {
        if (orderIds.isEmpty()) return List.of();
        if (orderIds.size() > 60) throw new BusinessException(400, "订单查询数量超出限制");
        List<ShopOrder> selected = orders.findAllByIds(orderIds).stream()
                .filter(order -> order.buyerUserId() == buyerId).toList();
        Map<Long, MerchantSummary> sellers = merchants.summariesOf(selected.stream().map(ShopOrder::merchantId).distinct().toList());
        boolean allowPointsPayment = runtimeSettings.allowPointsPayment();
        return selected.stream().map(order -> OrderViews.of(order, sellers.get(order.merchantId()), allowPointsPayment)).toList();
    }

    /** 我的订单详情，带状态迁移事件。 */
    @Transactional(readOnly = true)
    public OrderDetail getMine(long buyerId, long orderId) {
        ShopOrder order = orders.findById(orderId).orElseThrow(() ->
                new BusinessException(404, "commerce.order.not_found", "订单不存在"));
        if (order.buyerUserId() != buyerId) {
            throw new BusinessException(404, "commerce.order.not_found", "订单不存在");
        }
        return new OrderDetail(
                OrderViews.of(order, merchants.summaryOf(order.merchantId()).orElse(null), runtimeSettings.allowPointsPayment()),
                orders.findEvents(orderId));
    }

    /** 订单详情：视图 + 审计轨迹。 */
    public record OrderDetail(OrderView order, List<OrderPersistencePort.OrderEventRecord> events) { }
}
