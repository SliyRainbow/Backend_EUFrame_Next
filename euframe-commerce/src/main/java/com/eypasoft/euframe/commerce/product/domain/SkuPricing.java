package com.eypasoft.euframe.commerce.product.domain;

import com.eypasoft.euframe.common.exception.BusinessException;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 一条 SKU 的报价。
 *
 * <p><strong>不设"支付方式"枚举</strong>：一条 SKU 支持哪些支付方式，恰好等于它哪些价格非空。
 * 多一个枚举列就多一种自相矛盾的可能（声明支持积分、积分价却为空）。站点级的
 * {@code mall_policy.allowPointsPayment} 再对这个集合做一次收窄，那是策略层的事。</p>
 *
 * <p>金额一律 {@code numeric(19,2)}，与 {@code ledger.user_wallet.balance} 同精度。
 * 老 WordPress 商城用 {@code double(10,2)} 存金额，浮点累加会产生分位误差，不沿用。</p>
 *
 * <p>价格必须大于 0：0 元的订单无法支付（现金通道不收 0 元单），「免费」不是一种报价。
 * 这是报价本身的不变量，构造时就校验，库里的 CHECK 是同一条规则的兜底。</p>
 *
 * <p>单价上限则是上架规则，由聚合在新增规格、改价时调用 {@link #requireWithinLimits()}：
 * 它挡的是手误与恶意填值（多打几个 0），同时让订单总额的算术永远落在安全范围内——
 * 单价上限 × 数量上限 × 行数上限仍远小于 long 与 numeric(19,2) 的容量。
 * 不放进构造器，是因为从库里读出来的报价只还原事实，不该因为上限调过而读不出来。</p>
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
     * 统一小数位到 2。
     *
     * <p>用 {@link RoundingMode#UNNECESSARY} 而不是 HALF_UP：把 19.9 补成 19.90 是无损归一，
     * 应当接受；把 19.999 悄悄变成 20.00 则是替商户改价，必须报错让他自己决定。</p>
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
