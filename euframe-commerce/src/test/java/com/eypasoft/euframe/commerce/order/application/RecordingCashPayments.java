package com.eypasoft.euframe.commerce.order.application;

import com.eypasoft.euframe.commerce.order.application.port.out.CashPaymentPort;
import com.eypasoft.euframe.common.exception.BusinessException;

import java.util.ArrayList;
import java.util.List;

/**
 * 现金通道端口的替身：通道「说什么」由用例决定，并记下订单这边问过什么、关过哪些支付。
 *
 * <p>真实实现（payment 子域的 CashPaymentSettlement）的查单与落账由 PaymentServiceTest、
 * CashPaymentSettlementTest 覆盖；这里只关心订单这一侧有没有在对的时机问、问了之后怎么做。</p>
 */
public final class RecordingCashPayments implements CashPaymentPort {

    /** 通道对 confirmUnpaid 的回答。 */
    public enum Channel { UNPAID, PAID, UNREACHABLE }

    private Channel channel = Channel.UNPAID;
    private Runnable onPaid = () -> { };
    private final List<Long> confirmed = new ArrayList<>();
    private final List<Long> closed = new ArrayList<>();

    /** 通道接下来怎么回答。{@code onPaid} 在回答「已付」之前执行，用来模拟落账把订单结清。 */
    public void channelSays(Channel answer, Runnable onPaid) {
        this.channel = answer;
        this.onPaid = onPaid == null ? () -> { } : onPaid;
    }

    public void channelSays(Channel answer) {
        channelSays(answer, null);
    }

    @Override
    public boolean confirmUnpaid(long orderId) {
        confirmed.add(orderId);
        return switch (channel) {
            case UNPAID -> true;
            case PAID -> {
                onPaid.run();
                yield false;
            }
            case UNREACHABLE -> throw new BusinessException(502, "commerce.payment.query_failed",
                    "暂时无法确认支付状态，请稍后重试，请勿重复付款");
        };
    }

    @Override
    public void closeOpenPayments(long orderId) {
        closed.add(orderId);
    }

    /** 向通道核实过哪些订单。 */
    public List<Long> confirmed() {
        return List.copyOf(confirmed);
    }

    /** 关闭过哪些订单名下的现金支付。 */
    public List<Long> closed() {
        return List.copyOf(closed);
    }
}
