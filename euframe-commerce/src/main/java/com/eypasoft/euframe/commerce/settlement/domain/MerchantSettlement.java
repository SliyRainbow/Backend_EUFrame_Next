package com.eypasoft.euframe.commerce.settlement.domain;

import com.eypasoft.euframe.commerce.domain.PaymentMethod;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Objects;

/**
 * 一张单结算给店铺的结果，写下即定稿。
 *
 * <p>积分付的单：积分全额记给店主（积分付款不抽成）。余额与现金付的单：按结算时店铺分级的抽成比例算抽成，
 * 只抽商品金额——运费是店铺付给快递的成本，原样归店铺；店铺所得 = 成交额 − 抽成。抽成按分四舍五入——
 * 运费与比例都记在行上，事后对得上每一分钱是怎么来的（{@code ck_merchant_settlement_value} 也按同一算式核对）。</p>
 *
 * @param grossAmount      成交额（整单金额，含运费）；积分单为 null
 * @param shippingAmount   其中的运费，不抽成；积分单为 null
 * @param commissionRate   结算时的抽成比例，如 0.0500；积分单为 null
 * @param commissionAmount 平台抽成；积分单为 null
 * @param netAmount        店铺所得，可提现；积分单为 null
 * @param points           记给店主的积分；钱的单为 null
 */
public record MerchantSettlement(long id, long orderId, long merchantId, PaymentMethod paymentMethod,
                                 BigDecimal grossAmount, BigDecimal shippingAmount, BigDecimal commissionRate,
                                 BigDecimal commissionAmount, BigDecimal netAmount, Long points, Instant settledAt) {

    public static final long UNSAVED_ID = 0L;

    public MerchantSettlement {
        Objects.requireNonNull(paymentMethod, "paymentMethod");
        Objects.requireNonNull(settledAt, "settledAt");
    }

    /** 余额或现金付的单。抽成只按商品金额（成交额 − 运费）算。 */
    public static MerchantSettlement ofMoney(long orderId, long merchantId, PaymentMethod method, BigDecimal grossAmount,
                                             BigDecimal shippingAmount, BigDecimal commissionRate, Instant now) {
        if (method == PaymentMethod.POINTS) throw new IllegalArgumentException("points orders settle in points");
        if (grossAmount == null || grossAmount.signum() <= 0) {
            throw new IllegalArgumentException("settled amount must be positive");
        }
        if (shippingAmount == null || shippingAmount.signum() < 0 || shippingAmount.compareTo(grossAmount) >= 0) {
            throw new IllegalArgumentException("shipping must be within [0, gross)");
        }
        if (commissionRate == null || commissionRate.signum() < 0 || commissionRate.compareTo(BigDecimal.ONE) >= 0) {
            throw new IllegalArgumentException("commission rate must be within [0, 1)");
        }
        BigDecimal gross = grossAmount.setScale(2, RoundingMode.UNNECESSARY);
        BigDecimal shipping = shippingAmount.setScale(2, RoundingMode.UNNECESSARY);
        BigDecimal commission = gross.subtract(shipping).multiply(commissionRate).setScale(2, RoundingMode.HALF_UP);
        return new MerchantSettlement(UNSAVED_ID, orderId, merchantId, method, gross, shipping, commissionRate,
                commission, gross.subtract(commission), null, now);
    }

    /** 积分付的单：全额记给店主。 */
    public static MerchantSettlement ofPoints(long orderId, long merchantId, long points, Instant now) {
        if (points <= 0) throw new IllegalArgumentException("settled points must be positive");
        return new MerchantSettlement(UNSAVED_ID, orderId, merchantId, PaymentMethod.POINTS, null, null, null, null,
                null, points, now);
    }

    public MerchantSettlement withId(long persistedId) {
        return new MerchantSettlement(persistedId, orderId, merchantId, paymentMethod, grossAmount, shippingAmount,
                commissionRate, commissionAmount, netAmount, points, settledAt);
    }
}
