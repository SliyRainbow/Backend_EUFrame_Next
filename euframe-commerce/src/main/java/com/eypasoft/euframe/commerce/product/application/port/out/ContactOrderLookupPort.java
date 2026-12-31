package com.eypasoft.euframe.commerce.product.application.port.out;

import com.eypasoft.euframe.commerce.domain.OrderStatus;

import java.util.Optional;

/**
 * 店铺客服会话上下文所需的订单只读查询端口。
 *
 * <p>由商品域声明、订单域实现，保持 {@code merchant <- product <- order} 的单向依赖。</p>
 */
public interface ContactOrderLookupPort {

    Optional<ContactOrderSnapshot> findById(long orderId);

    record ContactOrderSnapshot(
            long id,
            String orderNo,
            long buyerUserId,
            long merchantId,
            OrderStatus status,
            String coverUrl,
            String summaryTitle
    ) { }
}
