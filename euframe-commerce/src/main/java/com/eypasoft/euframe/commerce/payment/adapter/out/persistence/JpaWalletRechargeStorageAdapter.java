package com.eypasoft.euframe.commerce.payment.adapter.out.persistence;

import com.eypasoft.euframe.commerce.payment.application.port.out.WalletRechargePersistencePort;
import com.eypasoft.euframe.commerce.payment.domain.WalletRechargeStatus;
import com.eypasoft.euframe.commerce.payment.domain.WalletRecharge;
import org.springframework.stereotype.Component;

import java.util.Optional;

/** 余额充值单存储端口的 JPA 实现。职责只有实体与领域互转。 */
@Component
class JpaWalletRechargeStorageAdapter implements WalletRechargePersistencePort {

    private final WalletRechargeRepository recharges;

    JpaWalletRechargeStorageAdapter(WalletRechargeRepository recharges) {
        this.recharges = recharges;
    }

    @Override
    public WalletRecharge save(WalletRecharge recharge) {
        WalletRechargeEntity entity = recharge.id() == WalletRecharge.UNSAVED_ID
                ? new WalletRechargeEntity(recharge.payNo(), recharge.userId(), recharge.amount())
                : loadExisting(recharge.id());
        entity.setStatus(recharge.status().name());
        entity.setChannelTradeNo(recharge.channelTradeNo());
        entity.setRawNotify(recharge.rawNotify());
        entity.setNotifyCount(recharge.notifyCount());
        entity.setPaidAt(recharge.paidAt());
        return toDomain(recharges.save(entity));
    }

    @Override
    public boolean recordAdditionalReceipt(long rechargeId, String tradeNo) {
        return recharges.insertAdditionalReceipt(rechargeId, tradeNo) == 1;
    }

    @Override
    public Optional<WalletRecharge> findByPayNo(String payNo) {
        return recharges.findByPayNo(payNo).map(JpaWalletRechargeStorageAdapter::toDomain);
    }

    @Override
    public Optional<WalletRecharge> findByPayNoForUpdate(String payNo) {
        return recharges.findByPayNoForUpdate(payNo).map(JpaWalletRechargeStorageAdapter::toDomain);
    }

    private WalletRechargeEntity loadExisting(long id) {
        return recharges.findById(id).orElseThrow(() ->
                new IllegalStateException("wallet recharge disappeared before save: " + id));
    }

    private static WalletRecharge toDomain(WalletRechargeEntity entity) {
        return WalletRecharge.rehydrate(entity.getId(), entity.getPayNo(), entity.getUserId(),
                entity.getAmount(), WalletRechargeStatus.valueOf(entity.getStatus()),
                entity.getChannelTradeNo(), entity.getRawNotify(),
                entity.getNotifyCount() == null ? 0 : entity.getNotifyCount(), entity.getPaidAt(), entity.getChannel());
    }
}
