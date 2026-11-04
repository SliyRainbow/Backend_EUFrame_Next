package com.eypasoft.euframe.commerce.settlement.domain;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * 店铺的钱：结算所得、提现中、已提现，以及由它们算出的可提现。
 *
 * @param settledNetAmount  累计结算所得（扣过抽成）
 * @param withdrawingAmount 已申请、还没办结的提现（排队与打款中）
 * @param withdrawnAmount   平台已经打出去的提现
 */
public record MerchantFunds(BigDecimal settledNetAmount, BigDecimal withdrawingAmount, BigDecimal withdrawnAmount) {

    public MerchantFunds {
        Objects.requireNonNull(settledNetAmount, "settledNetAmount");
        Objects.requireNonNull(withdrawingAmount, "withdrawingAmount");
        Objects.requireNonNull(withdrawnAmount, "withdrawnAmount");
    }

    /** 可提现：结算所得减去占着的——还没办结的与已打款的。驳回与撤回的不占。 */
    public BigDecimal availableAmount() {
        return settledNetAmount.subtract(withdrawingAmount).subtract(withdrawnAmount);
    }
}
