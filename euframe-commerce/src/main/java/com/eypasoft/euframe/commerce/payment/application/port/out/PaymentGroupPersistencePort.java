package com.eypasoft.euframe.commerce.payment.application.port.out;

import com.eypasoft.euframe.commerce.payment.domain.PaymentGroup;

import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Persistence outbound port for {@link PaymentGroup}.
 */
public interface PaymentGroupPersistencePort {

    /** Inserts a new payment group with its order shares, or updates an existing group's status/metadata. */
    PaymentGroup save(PaymentGroup group);

    Optional<PaymentGroup> findById(long groupId);

    Optional<PaymentGroup> findByOutTradeNo(String outTradeNo);

    /** Open ({@code CREATED}) payment groups that include {@code orderId}, newest first. */
    List<PaymentGroup> findOpenByOrder(long orderId);

    /** Batch-loads distinct open ({@code CREATED}) payment groups including any of {@code orderIds}, newest first. */
    default List<PaymentGroup> findOpenByOrderIds(Collection<Long> orderIds) {
        if (orderIds == null || orderIds.isEmpty()) return List.of();
        Map<Long, PaymentGroup> byId = new LinkedHashMap<>();
        for (Long orderId : orderIds) {
            for (PaymentGroup group : findOpenByOrder(orderId)) {
                byId.putIfAbsent(group.id(), group);
            }
        }
        return List.copyOf(byId.values());
    }

    /** Bulk-cancels open payment groups covering any of {@code orderIds}, optionally excluding {@code excludeGroupId}. */
    default void cancelOpenByOrderIds(Collection<Long> orderIds, Long excludeGroupId, Instant cancelledAt) {
        if (orderIds == null || orderIds.isEmpty()) return;
        for (PaymentGroup open : findOpenByOrderIds(orderIds)) {
            if (excludeGroupId != null && open.id() == excludeGroupId) {
                continue;
            }
            open.cancel(cancelledAt);
            save(open);
        }
    }

    /** Bulk-cancels the specified open payment group IDs in a single update. */
    default void cancelByIds(Collection<Long> groupIds, Instant cancelledAt) {
        if (groupIds == null || groupIds.isEmpty()) return;
        for (Long groupId : groupIds) {
            findById(groupId).ifPresent(group -> {
                if (group.isOpen()) {
                    group.cancel(cancelledAt);
                    save(group);
                }
            });
        }
    }

    /** Unpaid ({@code CREATED} or {@code CANCELLED}) payment groups that include {@code orderId}, newest first. */
    List<PaymentGroup> findUnpaidByOrder(long orderId, int limit);

    /** No-op implementation for legacy unit tests that do not exercise payment groups. */
    static PaymentGroupPersistencePort noop() {
        return new PaymentGroupPersistencePort() {
            @Override
            public PaymentGroup save(PaymentGroup group) {
                throw new UnsupportedOperationException("PaymentGroupPersistencePort not configured");
            }

            @Override
            public Optional<PaymentGroup> findById(long groupId) {
                return Optional.empty();
            }

            @Override
            public Optional<PaymentGroup> findByOutTradeNo(String outTradeNo) {
                return Optional.empty();
            }

            @Override
            public List<PaymentGroup> findOpenByOrder(long orderId) {
                return List.of();
            }

            @Override
            public List<PaymentGroup> findOpenByOrderIds(Collection<Long> orderIds) {
                return List.of();
            }

            @Override
            public void cancelOpenByOrderIds(Collection<Long> orderIds, Long excludeGroupId, Instant cancelledAt) {
                // no-op
            }

            @Override
            public void cancelByIds(Collection<Long> groupIds, Instant cancelledAt) {
                // no-op
            }

            @Override
            public List<PaymentGroup> findUnpaidByOrder(long orderId, int limit) {
                return List.of();
            }
        };
    }
}
