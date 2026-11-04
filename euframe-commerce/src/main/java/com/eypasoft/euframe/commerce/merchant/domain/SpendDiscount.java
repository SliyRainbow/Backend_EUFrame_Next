package com.eypasoft.euframe.commerce.merchant.domain;

import com.eypasoft.euframe.common.exception.BusinessException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;

/**
 * 店铺的满减：一张单的商品金额满 {@code threshold} 元减 {@code discount} 元，取够得着的最高一档；
 * 可设活动起止（都为空是长期有效）。
 *
 * <p>只作用于现金（余额、在线支付）：满减是钱的优惠，积分付的单不减——现金与积分不能混付，
 * 一张单的现金总额减了、积分总额不变，付哪种由买家在付款时选。包邮门槛按减过之后的商品金额判断。</p>
 *
 * <p>档位越高减得越多（否则买得多反而减得少，买家会以为算错了）；每档减的必须少于门槛。</p>
 */
public record SpendDiscount(List<Tier> tiers, Instant startsAt, Instant endsAt) {

    public static final int MAX_TIERS = 5;
    public static final BigDecimal MAX_THRESHOLD = new BigDecimal("1000000.00");

    public SpendDiscount {
        if (tiers == null || tiers.isEmpty() || tiers.size() > MAX_TIERS) {
            throw new BusinessException(400, "commerce.spend_discount.invalid_tiers", "满减要有 1 到 " + MAX_TIERS + " 档");
        }
        tiers = tiers.stream().sorted(Comparator.comparing(Tier::threshold)).toList();
        for (int index = 1; index < tiers.size(); index++) {
            Tier lower = tiers.get(index - 1);
            Tier higher = tiers.get(index);
            if (lower.threshold().compareTo(higher.threshold()) == 0) {
                throw new BusinessException(400, "commerce.spend_discount.duplicate_threshold", "同一个门槛只能有一档");
            }
            if (higher.discount().compareTo(lower.discount()) <= 0) {
                throw new BusinessException(400, "commerce.spend_discount.not_increasing", "门槛越高，减得应当越多");
            }
        }
        if (startsAt != null && endsAt != null && !endsAt.isAfter(startsAt)) {
            throw new BusinessException(400, "commerce.spend_discount.invalid_window", "结束时间要晚于开始时间");
        }
    }

    public boolean activeAt(Instant now) {
        return (startsAt == null || !now.isBefore(startsAt)) && (endsAt == null || now.isBefore(endsAt));
    }

    /** 这张单减多少：活动期内、商品金额够得着的最高一档；够不着或不在活动期为 0。 */
    public BigDecimal discountFor(BigDecimal goodsAmount, Instant now) {
        if (!activeAt(now)) return Tier.NONE;
        BigDecimal best = Tier.NONE;
        for (Tier tier : tiers) {
            if (goodsAmount.compareTo(tier.threshold()) >= 0) best = tier.discount();
        }
        return best;
    }

    /**
     * 一档：满 threshold 减 discount（元，至多两位小数）。
     */
    public record Tier(BigDecimal threshold, BigDecimal discount) {

        static final BigDecimal NONE = BigDecimal.ZERO.setScale(2);

        public Tier {
            threshold = money(threshold, "commerce.spend_discount.invalid_threshold", "满减门槛必须大于 0、不超过 "
                    + MAX_THRESHOLD.toPlainString() + " 元，最多两位小数");
            discount = money(discount, "commerce.spend_discount.invalid_discount", "减的金额必须大于 0，最多两位小数");
            if (threshold.compareTo(MAX_THRESHOLD) > 0) {
                throw new BusinessException(400, "commerce.spend_discount.invalid_threshold",
                        "满减门槛不能超过 " + MAX_THRESHOLD.toPlainString() + " 元");
            }
            if (discount.compareTo(threshold) >= 0) {
                throw new BusinessException(400, "commerce.spend_discount.discount_too_large", "减的金额必须少于门槛");
            }
        }

        private static BigDecimal money(BigDecimal value, String key, String message) {
            if (value == null || value.signum() <= 0 || value.stripTrailingZeros().scale() > 2) {
                throw new BusinessException(400, key, message);
            }
            return value.setScale(2, RoundingMode.UNNECESSARY);
        }
    }

}
