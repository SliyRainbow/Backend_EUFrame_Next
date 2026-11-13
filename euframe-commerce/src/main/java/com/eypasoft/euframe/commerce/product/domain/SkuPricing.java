package com.eypasoft.euframe.commerce.product.domain;

import com.eypasoft.euframe.common.exception.BusinessException;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * SKU 的现金价、积分价及划线价。
 *
 * <p>非空价格表示支持对应支付方式，站点策略可进一步限制可用方式。现金金额保持两位小数，
 * 有效价格必须大于零。{@link #requireWithinLimits()} 在报价写入时校验单价上限，历史报价读取不受新上限影响。</p>
 *
 * @param amount         现金价，为 null 表示不支持现金购买
 * @param points         积分价，为 null 表示不支持积分购买
 * @param originalAmount 划线价，可空；仅在有现金价时有意义
 */
public record SkuPricing(BigDecimal amount, Long points, BigDecimal originalAmount) {

    /** 与 numeric(19,2) 的小数位一致。 */
    public static final int MONEY_SCALE = 2;
    /** 现金单价上限（元）。划线价同一上限。 */
    public static final BigDecimal MAX_AMOUNT = new BigDecimal("100000.00");
    /** 积分单价上限。 */
    public static final long MAX_POINTS = 10_000_000L;

    public SkuPricing {
        amount = normalizeMoney(amount, "commerce.product.price_scale_invalid", "现金价最多两位小数");
        originalAmount = normalizeMoney(originalAmount, "commerce.product.original_price_scale_invalid", "划线价最多两位小数");

        if (amount == null && points == null) {
            throw new BusinessException(400, "commerce.product.price_required", "请至少设置现金价或积分价");
        }
        if (amount != null && amount.signum() <= 0) {
            throw new BusinessException(400, "commerce.product.price_not_positive", "现金价必须大于 0");
        }
        if (points != null && points <= 0) {
            throw new BusinessException(400, "commerce.product.points_not_positive", "积分价必须大于 0");
        }
        if (originalAmount != null) {
            if (amount == null) {
                throw new BusinessException(400, "commerce.product.original_price_without_price",
                        "设置划线价前需要先设置现金价");
            }
            // 划线价低于实售价是在误导买家，不是笔误就是有意为之，两种都不该放行。
            if (originalAmount.compareTo(amount) < 0) {
                throw new BusinessException(400, "commerce.product.original_price_below_price",
                        "划线价不能低于实售价");
            }
        }
    }

    /** 上架规则：单价（含划线价）不超过上限。新增规格与改价时由聚合调用。 */
    public void requireWithinLimits() {
        if (amount != null && amount.compareTo(MAX_AMOUNT) > 0) {
            throw new BusinessException(400, "commerce.product.price_too_high",
                    "现金价不能超过 " + MAX_AMOUNT.toPlainString() + " 元");
        }
        if (originalAmount != null && originalAmount.compareTo(MAX_AMOUNT) > 0) {
            throw new BusinessException(400, "commerce.product.original_price_too_high",
                    "划线价不能超过 " + MAX_AMOUNT.toPlainString() + " 元");
        }
        if (points != null && points > MAX_POINTS) {
            throw new BusinessException(400, "commerce.product.points_too_high",
                    "积分价不能超过 " + MAX_POINTS + " 积分");
        }
    }

    /** 是否接受现金支付。 */
    public boolean acceptsMoney() {
        return amount != null;
    }

    /** 是否接受积分支付。 */
    public boolean acceptsPoints() {
        return points != null;
    }

    /**
     * 使用 {@link RoundingMode#UNNECESSARY} 规范化两位小数，拒绝需要舍入的报价。
     */
    private static BigDecimal normalizeMoney(BigDecimal value, String messageKey, String message) {
        if (value == null) return null;
        try {
            return value.setScale(MONEY_SCALE, RoundingMode.UNNECESSARY);
        } catch (ArithmeticException e) {
            throw new BusinessException(400, messageKey, message);
        }
    }
}
