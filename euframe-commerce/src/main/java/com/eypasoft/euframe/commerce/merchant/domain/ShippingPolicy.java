package com.eypasoft.euframe.commerce.merchant.domain;

import com.eypasoft.euframe.common.exception.BusinessException;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 店铺的运费：一张订单收一份，现金与积分各一个价，各自可设包邮门槛。
 *
 * <p>规格可以只收现金、只收积分或两样都收，运费因此也分两种计价：用现金（余额、在线支付）付的单收
 * {@code feeAmount} 元，用积分付的单收 {@code feePoints} 积分——现金与积分不能混着付，积分单的运费只能是积分。
 * 商品金额（不含运费）达到门槛就免运费；门槛为 null 即不包邮。没设过运费的店按 {@link #FREE}：一律包邮，
 * 与上线运费之前的行为一致。</p>
 *
 * @param freeOverAmount 现金付时商品金额满多少元包邮；null 为不包邮
 * @param freeOverPoints 积分付时商品积分满多少包邮；null 为不包邮
 */
public record ShippingPolicy(BigDecimal feeAmount, long feePoints, BigDecimal freeOverAmount, Long freeOverPoints) {

    public static final BigDecimal MAX_FEE_AMOUNT = new BigDecimal("999.99");
    public static final long MAX_FEE_POINTS = 1_000_000L;
    public static final BigDecimal MAX_FREE_OVER_AMOUNT = new BigDecimal("1000000.00");
    public static final long MAX_FREE_OVER_POINTS = 100_000_000L;

    /** 不收运费。 */
    public static final ShippingPolicy FREE = new ShippingPolicy(BigDecimal.ZERO, 0L, null, null);

    public ShippingPolicy {
        feeAmount = money(feeAmount, BigDecimal.ZERO, MAX_FEE_AMOUNT, "commerce.shipping.invalid_fee_amount",
                "现金运费必须在 0 到 " + MAX_FEE_AMOUNT.toPlainString() + " 元之间，最多两位小数");
        if (feePoints < 0 || feePoints > MAX_FEE_POINTS) {
            throw new BusinessException(400, "commerce.shipping.invalid_fee_points",
                    "积分运费必须在 0 到 " + MAX_FEE_POINTS + " 之间");
        }
        if (freeOverAmount != null) {
            freeOverAmount = money(freeOverAmount, new BigDecimal("0.01"), MAX_FREE_OVER_AMOUNT,
                    "commerce.shipping.invalid_free_over_amount",
                    "现金包邮门槛必须大于 0、不超过 " + MAX_FREE_OVER_AMOUNT.toPlainString() + " 元，最多两位小数");
        }
        if (freeOverPoints != null && (freeOverPoints <= 0 || freeOverPoints > MAX_FREE_OVER_POINTS)) {
            throw new BusinessException(400, "commerce.shipping.invalid_free_over_points",
                    "积分包邮门槛必须大于 0、不超过 " + MAX_FREE_OVER_POINTS);
        }
    }

    /**
     * 这张单的运费：只按它能用的那种计价收（每行都有现金价才收现金运费，每行都有积分价才收积分运费），
     * 商品金额到了门槛就免。
     */
    public ShippingCharge chargeFor(BigDecimal goodsAmount, long goodsPoints, boolean cashPayable,
                                    boolean pointsPayable) {
        boolean amountWaived = freeOverAmount != null && goodsAmount.compareTo(freeOverAmount) >= 0;
        boolean pointsWaived = freeOverPoints != null && goodsPoints >= freeOverPoints;
        return new ShippingCharge(cashPayable && !amountWaived ? feeAmount : ShippingCharge.NONE.amount(),
                pointsPayable && !pointsWaived ? feePoints : 0L);
    }

    private static BigDecimal money(BigDecimal value, BigDecimal min, BigDecimal max, String key, String message) {
        if (value == null || value.compareTo(min) < 0 || value.compareTo(max) > 0
                || value.stripTrailingZeros().scale() > 2) {
            throw new BusinessException(400, key, message);
        }
        return value.setScale(2, RoundingMode.UNNECESSARY);
    }
}
