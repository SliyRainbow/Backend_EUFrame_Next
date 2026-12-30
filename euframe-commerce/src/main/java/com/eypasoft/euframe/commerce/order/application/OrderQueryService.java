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

    public OrderQueryService(OrderPersistencePort orders, MerchantDirectory merchants) {
        this.orders = orders;
        this.merchants = merchants;
    }

    /** 我的订单列表，新单在前。 */
    @Transactional(readOnly = true)
    public PageResult<OrderView> listMine(long buyerId, OrderStatus status, PageWindow window) {
        return listMine(buyerId, status, null, window);
    }

    /** 我的订单列表，新单在前；支持按订单号、商品标题、规格名与店铺名模糊搜索。 */
    @Transactional(readOnly = true)
    public PageResult<OrderView> listMine(long buyerId, OrderStatus status, String keyword, PageWindow window) {
        String normalizedKeyword = normalizeKeyword(keyword);
        PageResult<ShopOrder> page = orders.findByBuyer(buyerId, status, normalizedKeyword, window);
        // 一次取齐本页涉及的店铺名片，而不是每张订单查一次
        Map<Long, MerchantSummary> sellers = merchants.summariesOf(
                page.content().stream().map(ShopOrder::merchantId).distinct().toList());
        return page.map(order -> OrderViews.of(order, sellers.get(order.merchantId())));
    }

    private static String normalizeKeyword(String keyword) {
        if (keyword == null) return null;
        String trimmed = keyword.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    @Override
    @Transactional(readOnly = true)
    public List<OrderView> findMineByIds(long buyerId, Collection<Long> orderIds) {
        if (orderIds.isEmpty()) return List.of();
        if (orderIds.size() > 60) throw new BusinessException(400, "订单查询数量超出限制");
        List<ShopOrder> selected = orders.findAllByIds(orderIds).stream()
                .filter(order -> order.buyerUserId() == buyerId).toList();
        Map<Long, MerchantSummary> sellers = merchants.summariesOf(selected.stream().map(ShopOrder::merchantId).distinct().toList());
        return selected.stream().map(order -> OrderViews.of(order, sellers.get(order.merchantId()))).toList();
    }

    /** 我的订单详情，带状态迁移事件。 */
    @Transactional(readOnly = true)
    public OrderDetail getMine(long buyerId, long orderId) {
        ShopOrder order = orders.findById(orderId).orElseThrow(() ->
                new BusinessException(404, "commerce.order.not_found", "订单不存在"));
        if (order.buyerUserId() != buyerId) {
            throw new BusinessException(404, "commerce.order.not_found", "订单不存在");
        }
        return new OrderDetail(OrderViews.of(order, merchants.summaryOf(order.merchantId()).orElse(null)),
                orders.findEvents(orderId));
    }

    /** 订单详情：视图 + 审计轨迹。 */
    public record OrderDetail(OrderView order, List<OrderPersistencePort.OrderEventRecord> events) { }
}
