package com.eypasoft.euframe.commerce.payment.application;

import com.eypasoft.euframe.commerce.application.port.in.OverseeCashPaymentsUseCase;
import com.eypasoft.euframe.commerce.order.application.port.out.OrderPersistencePort;
import com.eypasoft.euframe.commerce.order.domain.ShopOrder;
import com.eypasoft.euframe.commerce.payment.application.port.out.PaymentAttemptPersistencePort;
import com.eypasoft.euframe.commerce.payment.domain.PaymentAttempt;
import com.eypasoft.euframe.commerce.payment.domain.PaymentAttemptStatus;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** 管理后台看现金通道的收款。只读；退款本身随售后一起做。 */
@Service
public class CashPaymentOversightService implements OverseeCashPaymentsUseCase {

    private final PaymentAttemptPersistencePort attempts;
    private final OrderPersistencePort orders;

    public CashPaymentOversightService(PaymentAttemptPersistencePort attempts, OrderPersistencePort orders) {
        this.attempts = attempts;
        this.orders = orders;
    }

    @Override
    @Transactional(readOnly = true)
    public List<CashPaymentView> paymentsOf(long orderId) {
        List<PaymentAttempt> found = attempts.findByOrder(orderId);
        Map<Long, String> orderNos = orderNosOf(found);
        return found.stream().map(attempt -> toView(attempt, orderNos)).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<CashPaymentView> refundsDue(PageWindow window) {
        PageResult<PaymentAttempt> page = attempts.findByStatus(PaymentAttemptStatus.UNAPPLIED, window);
        Map<Long, String> orderNos = orderNosOf(page.content());
        return page.map(attempt -> toView(attempt, orderNos));
    }

    /** 一页里的订单号一次查齐。 */
    private Map<Long, String> orderNosOf(List<PaymentAttempt> found) {
        if (found.isEmpty()) return Map.of();
        return orders.findAllByIds(found.stream().map(PaymentAttempt::orderId).distinct().toList()).stream()
                .collect(Collectors.toMap(ShopOrder::id, ShopOrder::orderNo));
    }

    private static CashPaymentView toView(PaymentAttempt attempt, Map<Long, String> orderNos) {
        return new CashPaymentView(attempt.payNo(), attempt.orderId(), orderNos.get(attempt.orderId()),
                attempt.status().name(), attempt.amount(), attempt.channelTradeNo(), attempt.paidAt());
    }
}
