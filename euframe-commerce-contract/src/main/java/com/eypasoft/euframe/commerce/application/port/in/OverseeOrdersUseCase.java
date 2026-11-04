package com.eypasoft.euframe.commerce.application.port.in;

import com.eypasoft.euframe.commerce.domain.OrderStatus;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * 管理后台的订单总览：全站订单、单张订单的状态变迁。只读——订单的处置（退款、仲裁）随售后一起做。
 *
 * <p>订单里有买家的收货信息，只给管理员（Web 层鉴权）。</p>
 */
public interface OverseeOrdersUseCase {

    /** 全站订单，新的在前；status、merchantId 为 null 时不过滤。 */
    PageResult<OrderView> list(OrderStatus status, Long merchantId, PageWindow window);

    /** 按订单号精确查找：客服拿着买家报的单号来查。 */
    Optional<OrderView> findByOrderNo(String orderNo);

    OrderView get(long orderId);

    /** 这张单的状态变迁，先发生的在前。 */
    List<OrderEventView> timeline(long orderId);

    /**
     * 一次状态变迁。from 与 to 相同的是没有改状态的留痕（比如收到了没能入账的付款）。
     *
     * @param from  创建事件为 null
     * @param actor BUYER / MERCHANT / ADMIN / SYSTEM
     */
    record OrderEventView(OrderStatus from, OrderStatus to, String actor, Long actorId, String note,
                          Instant createdAt) { }
}
