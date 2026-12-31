package com.eypasoft.euframe.commerce.payment.application.port.out;

import com.eypasoft.euframe.commerce.payment.domain.PaymentAttempt;
import com.eypasoft.euframe.commerce.payment.domain.PaymentAttemptStatus;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * 支付尝试的持久化出站端口。签名只用领域类型（对齐 order 子域的端口约定）。
 */
public interface PaymentAttemptPersistencePort {

    /** 新建或更新。返回带已落库 id 的尝试。 */
    PaymentAttempt save(PaymentAttempt attempt);

    /** Records an additional transaction once while the order is locked. */
    boolean recordAdditionalReceipt(long attemptId, String tradeNo);

    Optional<PaymentAttempt> findByPayNo(String payNo);

    /** 按 id 批量取（退款列表标注退的是哪一笔收款）。查不到的 id 不出现在结果里。 */
    List<PaymentAttempt> findAllByIds(Collection<Long> attemptIds);

    /**
     * 订单进行中的尝试（CREATED），新的在前。
     *
     * <p>可能不止一笔：每次发起支付都换一个单号（易支付的下单接口同一个 out_trade_no 只收一次），
     * 之前的链接留着——买家可能扫了旧码还没付完，那笔钱照样能结清订单。</p>
     */
    List<PaymentAttempt> findOpenByOrder(long orderId);

    /** Batch-loads open ({@code CREATED}) attempts for all {@code orderIds}, newest first. */
    default List<PaymentAttempt> findOpenByOrderIds(Collection<Long> orderIds) {
        if (orderIds == null || orderIds.isEmpty()) return List.of();
        return orderIds.stream()
                .distinct()
                .flatMap(orderId -> findOpenByOrder(orderId).stream())
                .toList();
    }

    /** Bulk-closes all open ({@code CREATED}) attempts for {@code orderIds} in a single update. */
    default void closeOpenByOrderIds(Collection<Long> orderIds) {
        if (orderIds == null || orderIds.isEmpty()) return;
        for (PaymentAttempt open : findOpenByOrderIds(orderIds)) {
            open.close();
            save(open);
        }
    }

    /** Bulk-inserts newly settled ({@code PAID}) per-order share attempts in a single database write. */
    default void saveAllSettled(List<PaymentAttempt> settledAttempts) {
        if (settledAttempts == null || settledAttempts.isEmpty()) return;
        for (PaymentAttempt attempt : settledAttempts) {
            save(attempt);
        }
    }

    /**
     * 订单还没收到过钱的尝试（进行中与已关闭），新的在前，至多 {@code limit} 笔。
     *
     * <p>买家点「我已支付」时要查的不只是进行中的尝试：订单已取消或已用余额付清之后，
     * 买家仍可能在旧的支付页付了款——那笔尝试已关闭，但钱到了就得记下来等着退。</p>
     */
    List<PaymentAttempt> findUnpaidByOrder(long orderId, int limit);

    /** 这张单的全部尝试，新的在前。后台看订单详情用。 */
    List<PaymentAttempt> findByOrder(long orderId);

    /** 某个状态的尝试，先建的在前。后台列待退款（UNAPPLIED）用，走 {@code idx_payment_attempt_status_created}。 */
    PageResult<PaymentAttempt> findByStatus(PaymentAttemptStatus status, PageWindow window);
}
