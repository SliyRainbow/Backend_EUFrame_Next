package com.eypasoft.euframe.commerce.aftersale.application;

import com.eypasoft.euframe.commerce.aftersale.application.port.out.RefundPersistencePort;
import com.eypasoft.euframe.commerce.aftersale.domain.Refund;
import com.eypasoft.euframe.commerce.domain.RefundStatus;
import com.eypasoft.euframe.commerce.payment.application.InMemoryPaymentAttempts;
import com.eypasoft.euframe.commerce.payment.domain.PaymentAttempt;
import com.eypasoft.euframe.commerce.payment.domain.PaymentAttemptStatus;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import org.springframework.dao.DataIntegrityViolationException;

import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;

/**
 * 退款记录存储端口的内存替身。存进去的是一份重建的拷贝，与真库同义。
 *
 * <p>复刻真库的三条唯一约束：退款单号唯一（{@code uk_refund_no}）、同一笔收款至多一笔没失败的退款
 * （{@code uk_refund_attempt_live}）、积分/余额付的单至多一笔没失败的退款（{@code uk_refund_order_wallet_live}）
 * ——「钱不会退两遍」在真库上靠的就是它们。「从没退过的未入账现金」要看收款，所以拿着收款存储。</p>
 */
final class InMemoryRefunds implements RefundPersistencePort {

    private final Map<Long, Refund> stored = new LinkedHashMap<>();
    private final AtomicLong sequence = new AtomicLong();
    private final InMemoryPaymentAttempts attempts;

    InMemoryRefunds(InMemoryPaymentAttempts attempts) {
        this.attempts = attempts;
    }

    @Override
    public Refund save(Refund refund) {
        long id = refund.id() == Refund.UNSAVED_ID ? sequence.incrementAndGet() : refund.id();
        for (Refund other : stored.values()) {
            if (other.id() == id) continue;
            if (other.refundNo().equals(refund.refundNo())) throw new DataIntegrityViolationException("uk_refund_no");
            boolean bothLive = other.status() != RefundStatus.FAILED && refund.status() != RefundStatus.FAILED;
            if (bothLive && refund.paymentAttemptId() != null
                    && refund.paymentAttemptId().equals(other.paymentAttemptId())) {
                throw new DataIntegrityViolationException("uk_refund_attempt_live");
            }
            if (bothLive && refund.paymentAttemptId() == null && other.paymentAttemptId() == null
                    && other.orderId() == refund.orderId()) {
                throw new DataIntegrityViolationException("uk_refund_order_wallet_live");
            }
        }
        Refund copy = copy(refund, id);
        stored.put(id, copy);
        return copy(copy, id);
    }

    @Override
    public Optional<Refund> findById(long refundId) {
        return Optional.ofNullable(stored.get(refundId)).map(refund -> copy(refund, refund.id()));
    }

    @Override
    public List<Refund> findByOrder(long orderId) {
        return newestFirst(refund -> refund.orderId() == orderId);
    }

    @Override
    public List<Refund> findByAfterSale(long afterSaleId) {
        return newestFirst(refund -> Objects.equals(refund.afterSaleId(), afterSaleId));
    }

    @Override
    public Optional<Refund> findLiveByPaymentAttempt(long paymentAttemptId) {
        return newestFirst(refund -> Objects.equals(refund.paymentAttemptId(), paymentAttemptId)
                && refund.status() != RefundStatus.FAILED).stream().findFirst();
    }

    @Override
    public PageResult<Refund> findByStatus(RefundStatus status, PageWindow window) {
        List<Refund> matched = stored.values().stream().filter(refund -> refund.status() == status)
                .sorted(Comparator.comparingLong(Refund::id)).map(refund -> copy(refund, refund.id())).toList();
        return PageResult.of(matched, window, matched.size());
    }

    @Override
    public long countByStatus(RefundStatus status) {
        return stored.values().stream()
                .filter(refund -> refund.status() == status)
                .count();
    }

    @Override
    public List<Long> findUnappliedPaymentsNeverRefunded(int limit) {
        return attempts.findByStatus(PaymentAttemptStatus.UNAPPLIED, new PageWindow(0, 1000)).content().stream()
                .map(PaymentAttempt::id)
                .filter(attemptId -> stored.values().stream()
                        .noneMatch(refund -> attemptId.equals(refund.paymentAttemptId())))
                .limit(limit)
                .toList();
    }

    @Override
    public List<Refund> findProcessingBefore(Instant before, int limit) {
        return stored.values().stream()
                .filter(refund -> refund.status() == RefundStatus.PROCESSING && refund.createdAt().isBefore(before))
                .sorted(Comparator.comparingLong(Refund::id))
                .limit(limit)
                .map(refund -> copy(refund, refund.id()))
                .toList();
    }

    /** 全部退款，按建立顺序。 */
    List<Refund> all() {
        return stored.values().stream().map(refund -> copy(refund, refund.id())).toList();
    }

    private List<Refund> newestFirst(Predicate<Refund> filter) {
        return stored.values().stream().filter(filter)
                .sorted(Comparator.comparingLong(Refund::id).reversed())
                .map(refund -> copy(refund, refund.id()))
                .toList();
    }

    private static Refund copy(Refund refund, long id) {
        return Refund.rehydrate(id, refund.refundNo(), refund.orderId(), refund.afterSaleId(),
                refund.paymentAttemptId(), refund.method(), refund.amount(), refund.points(), refund.status(),
                refund.channelResponse(), refund.failureReason(), refund.createdAt(), refund.finishedAt());
    }
}
