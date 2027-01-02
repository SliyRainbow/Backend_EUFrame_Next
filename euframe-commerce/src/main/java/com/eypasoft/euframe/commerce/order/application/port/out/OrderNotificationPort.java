package com.eypasoft.euframe.commerce.order.application.port.out;

import java.util.List;
import java.util.Map;

/**
 * 订单进展 → 买家或店主的站内通知。
 *
 * <p>commerce 不依赖 message 模块，桥接实现放在组合根（euframe-server），与作品审核、评论通知同一套做法：
 * 主事务提交后尽力投递，投递失败不影响订单本身。</p>
 */
public interface OrderNotificationPort {

    void publish(OrderNotice notice);

    /** 批量投递同一次操作触发的多条通知，避免 N 次独立事务与查询。 */
    default void publishAll(List<OrderNotice> notices) {
        if (notices == null || notices.isEmpty()) {
            return;
        }
        for (OrderNotice notice : notices) {
            if (notice != null) {
                publish(notice);
            }
        }
    }

    /**
     * @param details   通知里要显示的事实（发货的承运商与运单号、未入账的金额与渠道流水号），随事件不同而不同
     * @param dedupeKey 同一件事只通知一次：重复的通知、补单与通知同时落账，都不该让收件人收到两条
     */
    record OrderNotice(long recipientId, long orderId, String orderNo, Event event, Map<String, String> details,
                       String dedupeKey) {
        public OrderNotice {
            details = details == null ? Map.of() : Map.copyOf(details);
        }
    }

    enum Event {
        /** 买家付了款：店主该发货了 */
        MERCHANT_ORDER_PAID,
        /** 买家确认收货，或超过确认期限由系统代为确认：这张单完成了 */
        MERCHANT_ORDER_COMPLETED,
        /** 店铺发货了 */
        ORDER_SHIPPED,
        /** 超时未支付，系统取消了订单 */
        ORDER_TIMEOUT_CANCELLED,
        /** 超过确认期限，系统代为确认收货 */
        ORDER_AUTO_CONFIRMED,
        /** 收到一笔付款，但那时订单已不能再付：款项没有入账，会退回买家 */
        ORDER_PAYMENT_UNAPPLIED,
        /** 没能入账的那笔付款已退回 */
        ORDER_PAYMENT_RETURNED,
        /** 买家申请了售后：店主该答复了 */
        MERCHANT_AFTER_SALE_REQUESTED,
        /** 买家寄回了退货：店主收到后要确认 */
        MERCHANT_AFTER_SALE_RETURN_SHIPPED,
        /** 退货退款获得同意：买家该把货寄回了 */
        AFTER_SALE_APPROVED,
        /** 店主拒绝了售后：买家可以申请平台介入 */
        AFTER_SALE_REJECTED,
        /** 售后关闭（平台驳回、逾期没申请介入或没寄回） */
        AFTER_SALE_CLOSED,
        /** 售后退款已原路退回 */
        ORDER_REFUNDED
    }
}
