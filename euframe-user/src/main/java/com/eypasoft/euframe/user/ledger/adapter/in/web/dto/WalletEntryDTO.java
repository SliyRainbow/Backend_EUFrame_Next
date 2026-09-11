package com.eypasoft.euframe.user.ledger.adapter.in.web.dto;

import com.eypasoft.euframe.user.ledger.adapter.out.persistence.WalletEntry;
import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.time.Instant;

@Data
@Builder
public class WalletEntryDTO {
    private Long id;
    private Long userId;
    private String type;
    private BigDecimal amount;
    private BigDecimal balanceBefore;
    private BigDecimal balanceAfter;
    private String businessType;
    private String businessKey;
    private String description;
    private Instant createTime;

    public static WalletEntryDTO from(WalletEntry entry) {
        return WalletEntryDTO.builder()
                .id(entry.getId())
                .userId(entry.getUserId())
                .type(entry.getAssetType())
                .amount(entry.getAmount())
                .balanceBefore(entry.getBalanceBefore())
                .balanceAfter(entry.getBalanceAfter())
                .businessType(entry.getBusinessType())
                .businessKey(entry.getBusinessKey())
                .description(entry.getDescription())
                .createTime(entry.getCreatedAt())
                .build();
    }
}
