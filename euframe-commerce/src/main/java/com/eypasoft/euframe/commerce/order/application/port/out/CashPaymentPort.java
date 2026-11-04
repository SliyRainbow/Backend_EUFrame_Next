package com.eypasoft.euframe.commerce.order.application.port.out;

import com.eypasoft.euframe.common.exception.BusinessException;

/**
 * 订单对现金支付通道的两个问题，由 payment 子域实现。
 *
 * <p>payment 依赖 order（结算要改订单），所以端口放在这边、实现放在那边——
 * 反过来让 order 直接调 payment，两个子域就成了环。</p>
 */
public interface CashPaymentPort {

    /**
     * 关单之前向通道核实：这张单是不是已经付了钱，只是异步通知还在路上。
     *
     * <p>买家可能刚在易支付付完款、通知还没到，这时关单会把钱收了、单却取消了，库存也放给了别人。
     * 所以关单前先问通道：已付就当场按通知同样的规则结算。</p>
     *
     * <p><strong>必须在事务外调用</strong>：查单是一次最长 10 秒的网络请求，不能占着数据库连接等。
     * 结算本身在实现内部另开事务。</p>
     *
     * @return {@code true}：没有进行中的现金支付，或通道确认每个进行中的链接都还没付——可以关单；
     *         {@code false}：通道已经收到钱，订单已按支付结算，不能再关
     * @throws BusinessException 502：通道暂时查不到。不能当成未付——宁可晚一点关单，
     *                           也不能在钱可能已经到账的时候把单关掉
     */
    boolean confirmUnpaid(long orderId);

    /**
     * 订单离开待付（用积分或余额付清了，或者已取消）：关闭它名下每一个进行中的现金支付链接。
     *
     * <p>必须在订单状态迁移的同一事务里调用，二者同生共死。关掉之后买家若仍在旧的支付页付了款，
     * 那笔钱会被记成「未入账、待退款」，而不是再结算一次。</p>
     */
    void closeOpenPayments(long orderId);
}
