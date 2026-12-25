package com.eypasoft.euframe.commerce.merchant.application;

import com.eypasoft.euframe.commerce.domain.MerchantStatus;
import com.eypasoft.euframe.commerce.merchant.application.port.out.MerchantPersistencePort;
import com.eypasoft.euframe.user.api.MerchantAccountOwnershipQuery;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 向用户治理域提供店铺经营状态核验，防止审核员越权封禁仍在经营或待结算履约的店主账号。
 */
@Component
class MerchantAccountOwnershipAdapter implements MerchantAccountOwnershipQuery {

    private final MerchantPersistencePort merchants;

    MerchantAccountOwnershipAdapter(MerchantPersistencePort merchants) {
        this.merchants = merchants;
    }

    @Override
    @Transactional(readOnly = true)
    public boolean ownsActiveOrSuspendedMerchant(long userId) {
        if (userId <= 0) {
            return false;
        }
        return merchants.findByOwner(userId)
                .map(merchant -> merchant.status() != MerchantStatus.CLOSED)
                .orElse(false);
    }
}
