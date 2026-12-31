package com.eypasoft.euframe.commerce.payment.application;

import java.util.HashSet;
import com.eypasoft.euframe.commerce.payment.application.port.out.PaymentAttemptPersistencePort;
import com.eypasoft.euframe.commerce.payment.domain.PaymentAttempt;
import com.eypasoft.euframe.commerce.payment.domain.PaymentAttemptStatus;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import org.springframework.dao.DataIntegrityViolationException;

import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 支付尝试存储端口的内存替身。手写理由同 InMemoryOrders。
 *
 * <p>真库的两条唯一约束照样复刻：单号唯一（uk_payment_attempt_pay_no）、一张订单至多一笔 PAID
 * （uk_payment_attempt_order_paid）。替身比真库宽松，缺陷就会躲过单测。</p>
 */
public final class InMemoryPaymentAttempts implements PaymentAttemptPersistencePort {

    private static final Set<PaymentAttemptStatus> UNPAID =
            Set.of(PaymentAttemptStatus.CREATED, PaymentAttemptStatus.CLOSED);

    private final Map<Long, PaymentAttempt> stored = new LinkedHashMap<>();
    private final Map<Long, Set<String>> additionalReceipts = new LinkedHashMap<>();

    @Override
    public boolean recordAdditionalReceipt(long attemptId, String tradeNo) {
        return additionalReceipts.computeIfAbsent(attemptId, ignored -> new HashSet<>()).add(tradeNo);
    }

    private final AtomicLong sequence = new AtomicLong();

    @Override
    public PaymentAttempt save(PaymentAttempt attempt) {
        long id = attempt.id() == PaymentAttempt.UNSAVED_ID ? sequence.incrementAndGet() : attempt.id();
        requireUnique(id, attempt);
        PaymentAttempt saved = PaymentAttempt.rehydrate(id, attempt.payNo(), attempt.orderId(),
                attempt.channel(), attempt.amount(), attempt.status(), attempt.channelTradeNo(),
                attempt.rawNotify(), attempt.notifyCount(), attempt.paidAt());
        stored.put(id, saved);
        return saved;
    }

    @Override
    public Optional<PaymentAttempt> findByPayNo(String payNo) {
        return stored.values().stream().filter(a -> a.payNo().equals(payNo)).findFirst();
    }

    @Override
    public List<PaymentAttempt> findAllByIds(Collection<Long> attemptIds) {
        return attemptIds.stream().distinct().map(stored::get).filter(java.util.Objects::nonNull).toList();
    }

    @Override
    public List<PaymentAttempt> findOpenByOrder(long orderId) {
        return newestFirst(orderId, Set.of(PaymentAttemptStatus.CREATED), Integer.MAX_VALUE);
    }

    @Override
    public List<PaymentAttempt> findOpenByOrderIds(Collection<Long> orderIds) {
        if (orderIds == null || orderIds.isEmpty()) return List.of();
        Set<Long> idSet = Set.copyOf(orderIds);
        return stored.values().stream()
                .filter(a -> idSet.contains(a.orderId()) && a.status() == PaymentAttemptStatus.CREATED)
                .sorted(Comparator.comparingLong(PaymentAttempt::id).reversed())
                .toList();
    }

    @Override
    public void closeOpenByOrderIds(Collection<Long> orderIds) {
        if (orderIds == null || orderIds.isEmpty()) return;
        Set<Long> idSet = Set.copyOf(orderIds);
        for (PaymentAttempt attempt : List.copyOf(stored.values())) {
            if (idSet.contains(attempt.orderId()) && attempt.status() == PaymentAttemptStatus.CREATED) {
                attempt.close();
                save(attempt);
            }
        }
    }

    @Override
    public List<PaymentAttempt> findUnpaidByOrder(long orderId, int limit) {
        return newestFirst(orderId, UNPAID, limit);
    }

    @Override
    public List<PaymentAttempt> findByOrder(long orderId) {
        return newestFirst(orderId, Set.of(PaymentAttemptStatus.values()), Integer.MAX_VALUE);
    }

    @Override
    public PageResult<PaymentAttempt> findByStatus(PaymentAttemptStatus status, PageWindow window) {
        List<PaymentAttempt> matched = stored.values().stream()
                .filter(a -> a.status() == status)
                .sorted(Comparator.comparingLong(PaymentAttempt::id))
                .toList();
        return PageResult.of(matched, window, matched.size());
    }

    /** 这张单的全部尝试，按建立顺序。 */
    List<PaymentAttempt> ofOrder(long orderId) {
        return stored.values().stream()
                .filter(a -> a.orderId() == orderId)
                .sorted(Comparator.comparingLong(PaymentAttempt::id))
                .toList();
    }

    private List<PaymentAttempt> newestFirst(long orderId, Set<PaymentAttemptStatus> statuses, int limit) {
        return stored.values().stream()
                .filter(a -> a.orderId() == orderId && statuses.contains(a.status()))
                .sorted(Comparator.comparingLong(PaymentAttempt::id).reversed())
                .limit(limit)
                .toList();
    }

    private void requireUnique(long id, PaymentAttempt attempt) {
        for (PaymentAttempt other : stored.values()) {
            if (other.id() == id) continue;
            if (other.payNo().equals(attempt.payNo())) {
                throw new DataIntegrityViolationException("uk_payment_attempt_pay_no");
            }
            if (attempt.status() == PaymentAttemptStatus.PAID && other.orderId() == attempt.orderId()
                    && other.status() == PaymentAttemptStatus.PAID) {
                throw new DataIntegrityViolationException("uk_payment_attempt_order_paid");
            }
        }
    }
}
