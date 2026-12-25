package com.eypasoft.euframe.commerce.settlement.adapter.out.persistence;

import com.eypasoft.euframe.commerce.domain.PaymentMethod;
import com.eypasoft.euframe.commerce.settlement.application.port.out.SettlementPersistencePort;
import com.eypasoft.euframe.commerce.settlement.domain.MerchantSettlement;
import com.eypasoft.euframe.common.model.PageResult;
import com.eypasoft.euframe.common.model.PageWindow;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;

/** 商户结算存储端口的 JPA 实现。职责只有实体与领域互转。 */
@Component
class JpaSettlementStorageAdapter implements SettlementPersistencePort {

    private final MerchantSettlementRepository settlements;

    JpaSettlementStorageAdapter(MerchantSettlementRepository settlements) {
        this.settlements = settlements;
    }

    @Override
    public MerchantSettlement save(MerchantSettlement settlement) {
        MerchantSettlementEntity saved = settlements.saveAndFlush(new MerchantSettlementEntity(settlement.orderId(),
                settlement.merchantId(), settlement.paymentMethod().name(), settlement.grossAmount(),
                settlement.shippingAmount(), settlement.commissionRate(), settlement.commissionAmount(),
                settlement.netAmount(),
                settlement.points(), settlement.settledAt()));
        return settlement.withId(saved.getId());
    }

    @Override
    public List<Long> findSettleableOrderIds(Instant receivedBefore, int limit) {
        return settlements.findSettleableOrderIds(receivedBefore, Limit.of(limit));
    }

    @Override
    public PageResult<MerchantSettlement> findByMerchant(long merchantId, PageWindow window) {
        Page<MerchantSettlementEntity> page = settlements.findByMerchantIdOrderByIdDesc(merchantId,
                PageRequest.of(window.number(), window.size()));
        return PageResult.of(page.getContent().stream().map(JpaSettlementStorageAdapter::toDomain).toList(),
                window, page.getTotalElements());
    }

    @Override
    public SettledTotals settledTotalsOf(long merchantId) {
        MerchantSettlementRepository.SettledRow row = settlements.settledTotals(merchantId);
        return new SettledTotals(row.getGrossAmount(), row.getCommissionAmount(), row.getNetAmount(),
                row.getPoints(), row.getOrders());
    }

    @Override
    public PendingTotals pendingTotalsOf(long merchantId) {
        MerchantSettlementRepository.PendingRow row = settlements.pendingTotals(merchantId);
        return new PendingTotals(row.getAmount(), row.getPoints());
    }

    private static MerchantSettlement toDomain(MerchantSettlementEntity entity) {
        return new MerchantSettlement(entity.getId(), entity.getOrderId(), entity.getMerchantId(),
                PaymentMethod.valueOf(entity.getPaymentMethod()), entity.getGrossAmount(), entity.getShippingAmount(),
                entity.getCommissionRate(), entity.getCommissionAmount(), entity.getNetAmount(), entity.getPoints(),
                entity.getSettledAt());
    }
}
