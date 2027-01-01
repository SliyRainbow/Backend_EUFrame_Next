package com.eypasoft.euframe.commerce.payment.adapter.out.persistence;

import com.eypasoft.euframe.commerce.payment.application.port.out.PaymentAttemptPersistencePort;
import com.eypasoft.euframe.commerce.payment.domain.PaymentAttempt;
import com.eypasoft.euframe.commerce.payment.domain.PaymentAttemptStatus;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** 支付尝试存储端口的 JPA 实现。职责只有实体与领域互转。 */
@Component
class JpaPaymentAttemptStorageAdapter implements PaymentAttemptPersistencePort {

    private static final ObjectMapper JSON = JsonMapper.builder().build();
    private static final List<String> OPEN = List.of(PaymentAttemptStatus.CREATED.name());
    private static final List<String> UNPAID =
            List.of(PaymentAttemptStatus.CREATED.name(), PaymentAttemptStatus.CLOSED.name());

    private final PaymentAttemptRepository attempts;

    JpaPaymentAttemptStorageAdapter(PaymentAttemptRepository attempts) {
        this.attempts = attempts;
    }

    @Override
    public PaymentAttempt save(PaymentAttempt attempt) {
        PaymentAttemptEntity entity = attempt.id() == PaymentAttempt.UNSAVED_ID
                ? new PaymentAttemptEntity(attempt.payNo(), attempt.orderId(), attempt.channel(),
                        attempt.amount())
                : loadForUpdate(attempt.id());
        entity.setStatus(attempt.status().name());
        entity.setChannelTradeNo(attempt.channelTradeNo());
        entity.setRawNotify(attempt.rawNotify());
        entity.setNotifyCount(attempt.notifyCount());
        entity.setPaidAt(attempt.paidAt());
        return toDomain(attempts.save(entity));
    }

    @Override
    public boolean recordAdditionalReceipt(long attemptId, String tradeNo) {
        return attempts.insertAdditionalReceipt(attemptId, tradeNo) == 1;
    }

    @Override
    public Optional<PaymentAttempt> findByPayNo(String payNo) {
        return attempts.findByPayNo(payNo).map(JpaPaymentAttemptStorageAdapter::toDomain);
    }

    @Override
    public List<PaymentAttempt> findAllByIds(Collection<Long> attemptIds) {
        if (attemptIds == null || attemptIds.isEmpty()) return List.of();
        return attempts.findAllById(attemptIds).stream().map(JpaPaymentAttemptStorageAdapter::toDomain).toList();
    }

    @Override
    public List<PaymentAttempt> findOpenByOrder(long orderId) {
        return findByOrder(orderId, OPEN, Limit.unlimited());
    }

    @Override
    public List<PaymentAttempt> findOpenByOrderIds(Collection<Long> orderIds) {
        if (orderIds == null || orderIds.isEmpty()) return List.of();
        return attempts.findByOrderIdInAndStatusInOrderByIdDesc(orderIds, OPEN).stream()
                .map(JpaPaymentAttemptStorageAdapter::toDomain)
                .toList();
    }

    @Override
    public void closeOpenByOrderIds(Collection<Long> orderIds) {
        if (orderIds == null || orderIds.isEmpty()) return;
        attempts.closeOpenByOrderIds(orderIds, PaymentAttemptStatus.CREATED.name(), PaymentAttemptStatus.CLOSED.name());
    }

    @Override
    public void saveAllSettled(List<PaymentAttempt> settledAttempts) {
        if (settledAttempts == null || settledAttempts.isEmpty()) return;
        int size = settledAttempts.size();
        String[] payNos = new String[size];
        Long[] orderIds = new Long[size];
        BigDecimal[] amounts = new BigDecimal[size];
        for (int i = 0; i < size; i++) {
            PaymentAttempt attempt = settledAttempts.get(i);
            payNos[i] = attempt.payNo();
            orderIds[i] = attempt.orderId();
            amounts[i] = attempt.amount();
        }
        PaymentAttempt first = settledAttempts.getFirst();
        attempts.insertBatchSettled(
                payNos,
                orderIds,
                amounts,
                first.channel(),
                first.status().name(),
                first.channelTradeNo(),
                toJson(first.rawNotify()),
                first.notifyCount(),
                first.paidAt());
    }

    @Override
    public List<PaymentAttempt> findUnpaidByOrder(long orderId, int limit) {
        return findByOrder(orderId, UNPAID, Limit.of(limit));
    }

    @Override
    public List<PaymentAttempt> findByOrder(long orderId) {
        return attempts.findByOrderIdOrderByIdDesc(orderId).stream()
                .map(JpaPaymentAttemptStorageAdapter::toDomain)
                .toList();
    }

    @Override
    public PageResult<PaymentAttempt> findByStatus(PaymentAttemptStatus status, PageWindow window) {
        Page<PaymentAttemptEntity> page = attempts.findByStatusOrderByCreatedAtAscIdAsc(status.name(),
                PageRequest.of(window.number(), window.size()));
        return PageResult.of(page.getContent().stream().map(JpaPaymentAttemptStorageAdapter::toDomain).toList(),
                window, page.getTotalElements());
    }

    private List<PaymentAttempt> findByOrder(long orderId, List<String> statuses, Limit limit) {
        return attempts.findByOrderIdAndStatusInOrderByIdDesc(orderId, statuses, limit).stream()
                .map(JpaPaymentAttemptStorageAdapter::toDomain)
                .toList();
    }

    private PaymentAttemptEntity loadForUpdate(long id) {
        return attempts.findById(id).orElseThrow(() ->
                new IllegalStateException("payment attempt disappeared before save: " + id));
    }

    private static String toJson(Map<String, Object> rawNotify) {
        if (rawNotify == null) return "";
        try {
            return JSON.writeValueAsString(rawNotify);
        } catch (JacksonException ex) {
            throw new IllegalStateException("failed to serialize rawNotify for batch payment attempt insert", ex);
        }
    }

    private static PaymentAttempt toDomain(PaymentAttemptEntity entity) {
        return PaymentAttempt.rehydrate(entity.getId(), entity.getPayNo(), entity.getOrderId(),
                entity.getChannel(), entity.getAmount(), PaymentAttemptStatus.valueOf(entity.getStatus()),
                entity.getChannelTradeNo(), entity.getRawNotify(),
                entity.getNotifyCount() == null ? 0 : entity.getNotifyCount(), entity.getPaidAt());
    }
}
