package com.eypasoft.euframe.commerce.payment.application;

import com.eypasoft.euframe.commerce.payment.application.port.out.PaymentGroupPersistencePort;
import com.eypasoft.euframe.commerce.payment.domain.PaymentGroup;
import com.eypasoft.euframe.commerce.payment.domain.PaymentGroupStatus;
import org.springframework.dao.DataIntegrityViolationException;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/** In-memory test double for {@link PaymentGroupPersistencePort}. */
public final class InMemoryPaymentGroups implements PaymentGroupPersistencePort {

    private static final Set<PaymentGroupStatus> UNPAID =
            Set.of(PaymentGroupStatus.CREATED, PaymentGroupStatus.CANCELLED);

    private final Map<Long, PaymentGroup> stored = new LinkedHashMap<>();
    private final AtomicLong sequence = new AtomicLong();

    @Override
    public PaymentGroup save(PaymentGroup group) {
        long id = group.id() == PaymentGroup.UNSAVED_ID ? sequence.incrementAndGet() : group.id();
        for (PaymentGroup other : stored.values()) {
            if (other.id() != id && other.outTradeNo().equals(group.outTradeNo())) {
                throw new DataIntegrityViolationException("uk_payment_group_out_trade_no");
            }
        }
        PaymentGroup saved = PaymentGroup.rehydrate(
                id, group.outTradeNo(), group.buyerUserId(), group.channel(), group.totalAmount(),
                group.orders(), group.status(), group.channelTradeNo(), group.rawNotify(),
                group.notifyCount(), group.createdAt(), group.paidAt(), group.cancelledAt());
        stored.put(id, saved);
        return saved;
    }

    @Override
    public Optional<PaymentGroup> findById(long groupId) {
        return Optional.ofNullable(stored.get(groupId));
    }

    @Override
    public Optional<PaymentGroup> findByOutTradeNo(String outTradeNo) {
        return stored.values().stream()
                .filter(g -> g.outTradeNo().equals(outTradeNo))
                .findFirst();
    }

    @Override
    public List<PaymentGroup> findOpenByOrder(long orderId) {
        return newestFirst(orderId, Set.of(PaymentGroupStatus.CREATED), Integer.MAX_VALUE);
    }

    @Override
    public List<PaymentGroup> findUnpaidByOrder(long orderId, int limit) {
        return newestFirst(orderId, UNPAID, limit);
    }

    private List<PaymentGroup> newestFirst(long orderId, Set<PaymentGroupStatus> statuses, int limit) {
        return stored.values().stream()
                .filter(g -> statuses.contains(g.status()) && g.orderIds().contains(orderId))
                .sorted(Comparator.comparingLong(PaymentGroup::id).reversed())
                .limit(limit)
                .toList();
    }
}
