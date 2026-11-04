package com.eypasoft.euframe.user.ledger.domain;

import com.eypasoft.euframe.common.exception.BusinessException;

import java.util.Locale;

/**
 * 钱包资产类型。
 *
 * <p>取代散落在服务里的 {@code "BALANCE"} / {@code "POINTS"} 字符串常量：字符串比较写错一次
 * 就是一条查不到的流水，而枚举在编译期就拦住。</p>
 */
public enum WalletAsset {
    /** 现金余额，两位小数。 */
    BALANCE(2),
    /** 积分，整数。 */
    POINTS(0);

    private final int scale;

    WalletAsset(int scale) {
        this.scale = scale;
    }

    /** 该资产允许的小数位。金额不接受更细的精度，避免四舍五入产生对不上的流水。 */
    public int scale() {
        return scale;
    }

    public static WalletAsset parse(String raw) {
        String value = raw == null ? BALANCE.name() : raw.trim().toUpperCase(Locale.ROOT);
        for (WalletAsset asset : values()) {
            if (asset.name().equals(value)) return asset;
        }
        throw new BusinessException(400, "wallet.asset_unsupported", "钱包流水类型不支持");
    }
}
