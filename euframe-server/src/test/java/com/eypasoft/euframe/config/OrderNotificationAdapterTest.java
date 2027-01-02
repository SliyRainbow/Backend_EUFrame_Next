package com.eypasoft.euframe.config;

import com.eypasoft.euframe.commerce.order.application.port.out.OrderNotificationPort.Event;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderNotificationPort.OrderNotice;
import com.eypasoft.euframe.message.notification.application.NotificationService;
import com.eypasoft.euframe.message.notification.application.port.out.NotificationPersistencePort.NewNotification;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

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

    @Test
    @SuppressWarnings("unchecked")
    void publishAllDelegatesToRecordBatchOnce() {
        NotificationService batchNotifications = mock(NotificationService.class);
        AfterCommitSideEffects sideEffects = mock(AfterCommitSideEffects.class);
        doAnswer(invocation -> {
            Runnable work = invocation.getArgument(1);
            work.run();
            return null;
        }).when(sideEffects).run(anyString(), any(Runnable.class));

        OrderNotificationAdapter batchAdapter = new OrderNotificationAdapter(batchNotifications, sideEffects);
        batchAdapter.publishAll(null);
        batchAdapter.publishAll(List.of());
        verifyNoInteractions(sideEffects, batchNotifications);

        batchAdapter.publishAll(List.of(
                new OrderNotice(31L, 7L, "20260920080000123456", Event.MERCHANT_ORDER_PAID,
                        Map.of(), "order:7:MERCHANT_ORDER_PAID"),
                new OrderNotice(32L, 8L, "20260920080000123457", Event.ORDER_PAYMENT_UNAPPLIED,
                        Map.of("amount", "70.00", "tradeNo", "T-1"), "order:8:ORDER_PAYMENT_UNAPPLIED:T-1")));

        verify(sideEffects, times(1)).run(eq("order-notification-batch"), any(Runnable.class));
        ArgumentCaptor<List<NewNotification>> captor = ArgumentCaptor.forClass(List.class);
        verify(batchNotifications, times(1)).recordBatch(captor.capture());
        verify(batchNotifications, never()).record(anyLong(), any(), any(), any(), any(), any(), any());
        assertThat(captor.getValue()).containsExactly(
                new NewNotification(31L, "MERCHANT_ORDER_PAID", null, "ORDER", "7",
                        Map.of("orderNo", "20260920080000123456"), "order:7:MERCHANT_ORDER_PAID"),
                new NewNotification(32L, "ORDER_PAYMENT_UNAPPLIED", null, "ORDER", "8",
                        Map.of("orderNo", "20260920080000123457", "amount", "70.00", "tradeNo", "T-1"),
                        "order:8:ORDER_PAYMENT_UNAPPLIED:T-1"));
    }
}
