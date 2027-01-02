package com.eypasoft.euframe.config;

import com.eypasoft.euframe.commerce.order.application.port.out.OrderNotificationPort;
import com.eypasoft.euframe.message.notification.application.NotificationService;
import com.eypasoft.euframe.message.notification.application.port.out.NotificationPersistencePort.NewNotification;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 订单进展 → 买家或店主的站内通知；commerce 模块自身不依赖 message 模块。
 * 与作品审核、评论通知同一套写法：主事务提交后独立记录，通知失败不影响订单。
 *
 * <p>通知类型就是事件名（如 ORDER_SHIPPED、MERCHANT_ORDER_PAID），以系统身份发出（没有触发者）。
 * targetType 用 ORDER、targetId 用订单 id；给店主的类型以 MERCHANT_ 开头，前端据此跳商户后台的订单页，
 * 其余跳买家的订单页。payload 里总有 orderNo，其余是事件自己的事实（承运商与运单号、未入账的金额）。</p>
 */
@Component
public class OrderNotificationAdapter implements OrderNotificationPort {
    private final NotificationService notifications;
    private final AfterCommitSideEffects sideEffects;

    public OrderNotificationAdapter(NotificationService notifications, AfterCommitSideEffects sideEffects) {
        this.notifications = notifications;
        this.sideEffects = sideEffects;
    }

    @Override
    public void publish(OrderNotice notice) {
        sideEffects.run("order-notification", () -> record(notice));
    }

    @Override
    public void publishAll(List<OrderNotice> notices) {
        if (notices == null || notices.isEmpty()) {
            return;
        }
        List<NewNotification> records = notices.stream()
                .filter(Objects::nonNull)
                .map(OrderNotificationAdapter::toNewNotification)
                .toList();
        if (records.isEmpty()) {
            return;
        }
        sideEffects.run("order-notification-batch", () -> notifications.recordBatch(records));
    }

    private void record(OrderNotice notice) {
        Map<String, String> payload = new HashMap<>(notice.details());
        payload.put("orderNo", notice.orderNo());
        notifications.record(
                notice.recipientId(),
                notice.event().name(),
                null,
                "ORDER",
                String.valueOf(notice.orderId()),
                payload,
                notice.dedupeKey());
    }

    private static NewNotification toNewNotification(OrderNotice notice) {
        Map<String, String> payload = new HashMap<>(notice.details());
        payload.put("orderNo", notice.orderNo());
        return new NewNotification(
                notice.recipientId(),
                notice.event().name(),
                null,
                "ORDER",
                String.valueOf(notice.orderId()),
                payload,
                notice.dedupeKey());
    }
}
