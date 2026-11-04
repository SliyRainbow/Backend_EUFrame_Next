package com.eypasoft.euframe.commerce.product.domain;

import com.eypasoft.euframe.common.exception.BusinessException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * 商品的限时折扣：在 [startsAt, endsAt) 之内，这件商品所有规格的现金价与积分价都打 {@code rate} 折。
 *
 * <p>一件商品同时只有一个限时折扣（改就是整份替换，提前结束就是删掉）。折扣只改「此刻卖多少钱」：
 * 店面、购物车、结算报价与下单都按 {@link #applyTo} 算出的有效价，订单行快照的就是折后单价；
 * 店主编辑商品时看到的仍是原价——拿折后价当原价存回去，折扣一结束商品就永久降价了。</p>
 *
 * @param rate 折扣率，0.10 到 0.99、至多两位小数（0.85 即 8.5 折）
 */
public record FlashSale(long productId, BigDecimal rate, Instant startsAt, Instant endsAt) {

    public static final BigDecimal MIN_RATE = new BigDecimal("0.10");
    public static final BigDecimal MAX_RATE = new BigDecimal("0.99");
    /** 限时就该有限：一次最长一个月，长期降价请直接改价。 */
    public static final Duration MAX_DURATION = Duration.ofDays(31);

    private static final BigDecimal MIN_AMOUNT = new BigDecimal("0.01");

    public FlashSale {
        if (rate == null || rate.compareTo(MIN_RATE) < 0 || rate.compareTo(MAX_RATE) > 0
                || rate.stripTrailingZeros().scale() > 2) {
            throw new BusinessException(400, "commerce.flash_sale.invalid_rate", "折扣必须在 1 折到 9.9 折之间（如 0.85 为 8.5 折）");
        }
        rate = rate.setScale(2, RoundingMode.UNNECESSARY);
        Objects.requireNonNull(startsAt, "startsAt");
        Objects.requireNonNull(endsAt, "endsAt");
        if (!endsAt.isAfter(startsAt)) {
            throw new BusinessException(400, "commerce.flash_sale.invalid_window", "结束时间要晚于开始时间");
        }
        if (Duration.between(startsAt, endsAt).compareTo(MAX_DURATION) > 0) {
            throw new BusinessException(400, "commerce.flash_sale.too_long", "限时折扣最长 31 天，长期降价请直接改价");
        }
    }

    public boolean activeAt(Instant now) {
        return !now.isBefore(startsAt) && now.isBefore(endsAt);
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
