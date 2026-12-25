package com.eypasoft.euframe.commerce.payment.application.port.out;

import com.eypasoft.euframe.commerce.payment.domain.WalletRecharge;

import java.util.Optional;

/** 余额充值单的持久化出站端口。签名只用领域类型。 */
public interface WalletRechargePersistencePort {

    /** 新建或更新。返回带已落库 id 的充值单。 */
    WalletRecharge save(WalletRecharge recharge);

    boolean recordAdditionalReceipt(long rechargeId, String tradeNo);

    Optional<WalletRecharge> findByPayNo(String payNo);

    /** Serializes settlement and notification evidence changes within the caller's transaction. */
    Optional<WalletRecharge> findByPayNoForUpdate(String payNo);
}
