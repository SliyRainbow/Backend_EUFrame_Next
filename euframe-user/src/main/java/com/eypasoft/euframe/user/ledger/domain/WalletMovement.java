package com.eypasoft.euframe.user.ledger.domain;

import java.math.BigDecimal;

/**
 * 一次余额变更的完整结果：变更前后、差额，以及变更后的钱包状态。
 *
 * <p>流水的 before/amount/after 由聚合一次算出，应用层只负责落库——
 * 之前这三个值在 {@code creditPoints} 与 {@code adjustTo} 里各算一遍，是对账错误的温床。</p>
 *
 * @param asset  变更的资产类型
 * @param before 变更前余额
 * @param delta  差额（负数表示扣减）
 * @param after  变更后余额，恒等于 {@code before + delta}
 * @param result 变更后的钱包整体状态
 */
public record WalletMovement(
        WalletAsset asset,
        BigDecimal before,
        BigDecimal delta,
        BigDecimal after,
        WalletBalance result
) {
    public WalletMovement {
        java.util.Objects.requireNonNull(asset, "asset");
        java.util.Objects.requireNonNull(result, "result");
        if (before.add(delta).compareTo(after) != 0) {
            throw new IllegalStateException("wallet movement must balance: before + delta = after");
        }
        if (result.amountOf(asset).compareTo(after) != 0) throw new IllegalStateException("movement must match the resulting wallet");
    }

    /** 金额没有变化：调用方可以直接跳过写流水。 */
    public boolean isNoop() {
        return delta.signum() == 0;
    }
}
