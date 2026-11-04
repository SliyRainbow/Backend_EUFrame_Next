package com.eypasoft.euframe.user.ledger.domain;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * 钱包流水的领域视图。
 *
 * <p>应用层原本直接返回 web DTO（{@code WalletEntryDTO}），等于让内层依赖入站适配器的形状；
 * 换接口协议就得改应用层。这里是领域侧的记录，web DTO 从它映射。</p>
 */
public record WalletHistoryEntry(
        long id,
        long userId,
        WalletAsset asset,
        BigDecimal amount,
        BigDecimal balanceBefore,
        BigDecimal balanceAfter,
        String businessType,
        String businessKey,
        String description,
        Instant createdAt
) {
}
