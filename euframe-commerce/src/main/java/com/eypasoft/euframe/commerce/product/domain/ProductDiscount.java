package com.eypasoft.euframe.commerce.product.domain;

import com.eypasoft.euframe.common.exception.BusinessException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * 商品折扣：生效期间，所有规格的现金价与积分价均乘以 {@code rate}。
 *
 * <p>一件商品至多配置一项折扣，修改时整份替换，取消时删除。结束时间为空表示长期有效。
 * 店面、购物车、结算报价与下单均使用 {@link #applyTo} 计算有效价格，订单行保存成交单价快照。
 * 原始规格价格不随活动变更，取消活动后恢复原价，历史订单保持成交时的价格。</p>
 *
 * @param productId 参与活动的商品
 * @param name 活动名称，可空，最长 60 个字符
 * @param rate 折扣率，0.10 到 0.99、至多两位小数（0.85 即 8.5 折）
 * @param startsAt 生效时间，包含该时刻
 * @param endsAt 结束时间，不含该时刻；为空表示不自动结束
 */
public record ProductDiscount(long productId, String name, BigDecimal rate, Instant startsAt, Instant endsAt) {

    public static final BigDecimal MIN_RATE = new BigDecimal("0.10");
    public static final BigDecimal MAX_RATE = new BigDecimal("0.99");
    public static final int NAME_MAX_LENGTH = 60;
    /** 设置结束时间的折扣最长持续 31 天；长期活动不设置结束时间。 */
    public static final Duration MAX_DURATION = Duration.ofDays(31);

    private static final BigDecimal MIN_AMOUNT = new BigDecimal("0.01");

    public ProductDiscount {
        name = name == null || name.isBlank() ? null : name.strip();
        if (name != null && name.length() > NAME_MAX_LENGTH) {
            throw new BusinessException(400, "commerce.product_discount.name_too_long", "活动名称最多 60 个字符");
        }
        if (rate == null || rate.compareTo(MIN_RATE) < 0 || rate.compareTo(MAX_RATE) > 0
                || rate.stripTrailingZeros().scale() > 2) {
            throw new BusinessException(400, "commerce.product_discount.invalid_rate", "折扣必须在 1 折到 9.9 折之间（如 0.85 为 8.5 折）");
        }
        rate = rate.setScale(2, RoundingMode.UNNECESSARY);
        Objects.requireNonNull(startsAt, "startsAt");
        if (endsAt != null && !endsAt.isAfter(startsAt)) {
            throw new BusinessException(400, "commerce.product_discount.invalid_window", "结束时间要晚于开始时间");
        }
        if (endsAt != null && Duration.between(startsAt, endsAt).compareTo(MAX_DURATION) > 0) {
            throw new BusinessException(400, "commerce.product_discount.too_long", "限时折扣最长 31 天，长期活动请不设结束时间");
        }
    }

    public boolean activeAt(Instant now) {
        return !now.isBefore(startsAt) && (endsAt == null || now.isBefore(endsAt));
    }

    /**
     * 这条规格在折扣期间的报价：现金价、积分价各打折（四舍五入，至少 0.01 元 / 1 积分），
     * 折前的价钱成为划线价（原本有更高的划线价就保留那个）。
     */
    public SkuPricing applyTo(SkuPricing regular) {
        BigDecimal amount = regular.amount() == null ? null
                : regular.amount().multiply(rate).setScale(SkuPricing.MONEY_SCALE, RoundingMode.HALF_UP).max(MIN_AMOUNT);
        Long points = regular.points() == null ? null
                : Math.max(1L, new BigDecimal(regular.points()).multiply(rate).setScale(0, RoundingMode.HALF_UP)
                        .longValueExact());
        BigDecimal struck = regular.amount() == null ? null
                : regular.originalAmount() == null ? regular.amount() : regular.originalAmount().max(regular.amount());
        return new SkuPricing(amount, points, struck);
    }
}
