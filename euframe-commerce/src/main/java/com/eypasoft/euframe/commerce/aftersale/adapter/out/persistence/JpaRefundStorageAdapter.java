package com.eypasoft.euframe.commerce.aftersale.adapter.out.persistence;

import com.eypasoft.euframe.commerce.aftersale.application.port.out.RefundPersistencePort;
import com.eypasoft.euframe.commerce.aftersale.domain.Refund;
import com.eypasoft.euframe.commerce.domain.PaymentMethod;
import com.eypasoft.euframe.commerce.domain.RefundStatus;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** 退款执行记录存储端口的 JPA 实现。职责只有实体与领域互转。 */
@Component
class JpaRefundStorageAdapter implements RefundPersistencePort {

    private final RefundRepository refunds;

    JpaRefundStorageAdapter(RefundRepository refunds) {
        this.refunds = refunds;
    }

    @Override
    public Refund save(Refund refund) {
        RefundEntity entity = refund.id() == Refund.UNSAVED_ID
                ? new RefundEntity(refund.refundNo(), refund.orderId(), refund.afterSaleId(),
                        refund.paymentAttemptId(), refund.method().name(), refund.amount(), refund.points(),
                        refund.createdAt())
                : refunds.findById(refund.id()).orElseThrow(() ->
                        new IllegalStateException("refund disappeared before save: " + refund.refundNo()));
        entity.apply(refund.status().name(), refund.channelResponse(), refund.failureReason(), refund.finishedAt());
        return toDomain(refunds.saveAndFlush(entity));
    }

    @Override
    public Optional<Refund> findById(long refundId) {
        return refunds.findById(refundId).map(JpaRefundStorageAdapter::toDomain);
    }

    @Override
    public List<Refund> findByOrder(long orderId) {
        return refunds.findByOrderIdOrderByIdDesc(orderId).stream().map(JpaRefundStorageAdapter::toDomain).toList();
    }

    @Override
    public List<Refund> findByAfterSale(long afterSaleId) {
        return refunds.findByAfterSaleIdOrderByIdDesc(afterSaleId).stream()
                .map(JpaRefundStorageAdapter::toDomain).toList();
    }

    @Override
    public Optional<Refund> findLiveByPaymentAttempt(long paymentAttemptId) {
        return refunds.findFirstByPaymentAttemptIdAndStatusNot(paymentAttemptId, RefundStatus.FAILED.name())
                .map(JpaRefundStorageAdapter::toDomain);
    }

    @Override
    public PageResult<Refund> findByStatus(RefundStatus status, PageWindow window) {
        Page<RefundEntity> page = refunds.findByStatusOrderByIdAsc(status.name(),
                PageRequest.of(window.number(), window.size()));
        return PageResult.of(page.getContent().stream().map(JpaRefundStorageAdapter::toDomain).toList(),
                window, page.getTotalElements());
    }

    @Override
    public long countByStatus(RefundStatus status) {
        return refunds.countByStatus(Objects.requireNonNull(status, "status").name());
    }

    @Override
    public List<Long> findUnappliedPaymentsNeverRefunded(int limit) {
        return refunds.findUnappliedPaymentsNeverRefunded(Limit.of(limit));
    }

    @Override
    public List<Refund> findProcessingBefore(Instant before, int limit) {
        return refunds.findByStatusAndCreatedAtBeforeOrderByIdAsc(RefundStatus.PROCESSING.name(), before,
                Limit.of(limit)).stream().map(JpaRefundStorageAdapter::toDomain).toList();
    }

    private static Refund toDomain(RefundEntity entity) {
        return Refund.rehydrate(entity.getId(), entity.getRefundNo(), entity.getOrderId(), entity.getAfterSaleId(),
                entity.getPaymentAttemptId(), PaymentMethod.valueOf(entity.getMethod()), entity.getAmount(),
                entity.getPoints(), RefundStatus.valueOf(entity.getStatus()), entity.getChannelResponse(),
                entity.getFailureReason(), entity.getCreatedAt(), entity.getFinishedAt());
    }
}
