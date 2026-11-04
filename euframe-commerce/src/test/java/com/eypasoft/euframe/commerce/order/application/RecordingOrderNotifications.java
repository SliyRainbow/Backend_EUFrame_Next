package com.eypasoft.euframe.commerce.order.application;

import com.eypasoft.euframe.commerce.merchant.application.MerchantStorageStub;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderNotificationPort;

import java.util.ArrayList;
import java.util.List;

/**
 * 订单通知端口的替身：记下发出了哪些通知。真实投递（提交后、去重、写进消息模块）由组合根的适配器负责。
 */
public final class RecordingOrderNotifications implements OrderNotificationPort {

    private final List<OrderNotice> published = new ArrayList<>();

    @Override
    public void publish(OrderNotice notice) {
        published.add(notice);
    }

    /** 接在给定商户替身上的通知编排：店主按店铺查。 */
    public OrderNotifier notifier(MerchantStorageStub merchants) {
        return new OrderNotifier(this, merchants);
    }

    public List<OrderNotice> published() {
        return List.copyOf(published);
    }

    /** 发给这个人的通知事件，按发出顺序。 */
    public List<Event> eventsFor(long recipientId) {
        return published.stream().filter(notice -> notice.recipientId() == recipientId)
                .map(OrderNotice::event).toList();
    }
}
