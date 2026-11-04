package com.eypasoft.euframe.user.ledger.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * 从钱包扣的一笔：哪种资产、扣多少。系统商城（装扮、内容通行证）用它核对买家确认过的价、交给钱包扣款、记进购买记录。
 *
 * <p>数额按资产的精度存：积分是整数，余额按分计。比资产精度更细的数额是调用方的错（标价早就校验过），直接拒绝，
 * 不替谁四舍五入——舍入出来的一分钱就是一条对不上的流水。</p>
 *
 * @param value 扣多少，单位随资产：积分或元
 */
public record WalletCharge(WalletAsset asset, BigDecimal value) {

    public WalletCharge {
        Objects.requireNonNull(asset, "asset");
        if (value == null || value.signum() <= 0) throw new IllegalArgumentException("a charge must be positive");
        try {
            value = value.setScale(asset.scale(), RoundingMode.UNNECESSARY);
        } catch (ArithmeticException tooPrecise) {
            throw new IllegalArgumentException(asset + " charge is more precise than the asset allows", tooPrecise);
        }
    }

    public static WalletCharge ofPoints(long points) {
        return new WalletCharge(WalletAsset.POINTS, BigDecimal.valueOf(points));
    }

    public static WalletCharge ofBalance(BigDecimal amount) {
        return new WalletCharge(WalletAsset.BALANCE, amount);
    }

    /** 从购买记录的两列重建：积分付只有积分、余额付只有金额，与表上的 CHECK 同口径。 */
    public static WalletCharge of(WalletAsset asset, Long points, BigDecimal amount) {
        boolean consistent = asset == WalletAsset.POINTS ? points != null && amount == null : amount != null && points == null;
        if (!consistent) throw new IllegalArgumentException("recorded charge does not match " + asset);
        return asset == WalletAsset.POINTS ? ofPoints(points) : ofBalance(amount);
    }

    /** 积分付时扣的积分；余额付时为空。 */
    public Long points() {
        return asset == WalletAsset.POINTS ? value.longValueExact() : null;
    }

    /** 余额付时扣的金额（元）；积分付时为空。 */
    public BigDecimal amount() {
        return asset == WalletAsset.BALANCE ? value : null;
    }

    /** 买家下单前看到的价是不是还是这个。没确认过的（空）不算。 */
    public boolean matches(BigDecimal confirmed) {
        return confirmed != null && confirmed.compareTo(value) == 0;
    }
}
