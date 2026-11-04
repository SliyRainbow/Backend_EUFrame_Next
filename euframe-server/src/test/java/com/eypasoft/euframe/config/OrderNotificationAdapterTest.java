package com.eypasoft.euframe.config;

import com.eypasoft.euframe.commerce.order.application.port.out.OrderNotificationPort.Event;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderNotificationPort.OrderNotice;
import com.eypasoft.euframe.message.notification.application.NotificationService;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.Map;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class OrderNotificationAdapterTest {

    private final NotificationService notifications = mock(NotificationService.class);
    private final OrderNotificationAdapter adapter = new OrderNotificationAdapter(notifications,
            new AfterCommitSideEffects(mock(PlatformTransactionManager.class)));

    @Test
    void anOrderNoticeBecomesASystemNotificationAboutTheOrder() {
        adapter.publish(new OrderNotice(21L, 7L, "20260920080000123456", Event.ORDER_SHIPPED,
                Map.of("carrier", "顺丰速运", "trackingNo", "SF1"), "order:7:ORDER_SHIPPED"));

        // 系统身份（没有触发者）、目标是订单；单号随 payload 下发，前端不必再查一次订单
        verify(notifications).record(21L, "ORDER_SHIPPED", null, "ORDER", "7",
                Map.of("orderNo", "20260920080000123456", "carrier", "顺丰速运", "trackingNo", "SF1"),
                "order:7:ORDER_SHIPPED");
    }
}
