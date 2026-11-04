package com.eypasoft.euframe.user.ledger.domain;

import com.eypasoft.euframe.common.exception.BusinessException;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 系统商城里一件东西的标价（装扮、内容通行证套餐）：积分价、余额价至少设一个，各自为正，上限与商户商品相同。
 * 余额价按分计，超过两位小数直接拒绝，不替管理员四舍五入。
 *
 * @param points 积分价，空为不收积分
 * @param amount 余额价（元），空为不收余额
 */
public record WalletPrice(Long points, BigDecimal amount) {

    public static final long MAX_POINTS = 10_000_000L;
    public static final BigDecimal MAX_AMOUNT = new BigDecimal("100000.00");

    public WalletPrice {
        if (points == null && amount == null) {
            throw invalid("wallet.price_required", "积分价和余额价至少填一个");
        }
        if (points != null && (points <= 0 || points > MAX_POINTS)) {
            throw invalid("wallet.price_points_invalid", "积分价要在 1 到 " + MAX_POINTS + " 之间");
        }
        if (amount != null) {
            if (amount.signum() <= 0 || amount.compareTo(MAX_AMOUNT) > 0) {
                throw invalid("wallet.price_amount_invalid",
                        "余额价要大于 0、不超过 " + MAX_AMOUNT.toPlainString() + " 元");
            }
            try {
                amount = amount.setScale(WalletAsset.BALANCE.scale(), RoundingMode.UNNECESSARY);
            } catch (ArithmeticException tooPrecise) {
                throw invalid("wallet.price_amount_invalid", "余额价最多两位小数");
            }
        }
    }

    public boolean accepts(WalletAsset asset) {
        return asset == WalletAsset.POINTS ? points != null : amount != null;
    }

    /** 按付款方式取应付。不收这种付款方式是 400。 */
    public WalletCharge chargeFor(WalletAsset asset) {
        if (asset == null || !accepts(asset)) {
            throw invalid("wallet.payment_method_unavailable", "这件商品不支持这种付款方式");
        }
        return asset == WalletAsset.POINTS ? WalletCharge.ofPoints(points) : WalletCharge.ofBalance(amount);
    }

    private static BusinessException invalid(String code, String message) {
        return new BusinessException(400, code, message);
    }
}
