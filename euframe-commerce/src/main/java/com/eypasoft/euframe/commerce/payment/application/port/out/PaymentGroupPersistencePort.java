package com.eypasoft.euframe.commerce.payment.application.port.out;

import com.eypasoft.euframe.commerce.payment.domain.PaymentGroup;

import java.util.List;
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
            public List<PaymentGroup> findUnpaidByOrder(long orderId, int limit) {
                return List.of();
            }
        };
    }
}
