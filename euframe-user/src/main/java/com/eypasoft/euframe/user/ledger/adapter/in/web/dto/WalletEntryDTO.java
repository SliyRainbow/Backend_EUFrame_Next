package com.eypasoft.euframe.user.ledger.adapter.in.web.dto;

import com.eypasoft.euframe.user.ledger.domain.WalletHistoryEntry;
import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.time.Instant;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;

@Data
@Builder
public class WalletEntryDTO {
    @JsonSerialize(using = com.fasterxml.jackson.databind.ser.std.ToStringSerializer.class)
    private Long id;
    @JsonSerialize(using = com.fasterxml.jackson.databind.ser.std.ToStringSerializer.class)
    private Long userId;
    private String type;
    @JsonSerialize(using = com.fasterxml.jackson.databind.ser.std.ToStringSerializer.class)
    private BigDecimal amount;
    @JsonSerialize(using = com.fasterxml.jackson.databind.ser.std.ToStringSerializer.class)
    private BigDecimal balanceBefore;
    @JsonSerialize(using = com.fasterxml.jackson.databind.ser.std.ToStringSerializer.class)
    private BigDecimal balanceAfter;
    private String businessType;
    private String businessKey;
    private String description;
    private Instant createTime;

    public static WalletEntryDTO from(WalletHistoryEntry entry) {
        return WalletEntryDTO.builder()
                .id(entry.id())
                .userId(entry.userId())
                .type(entry.asset().name())
                .amount(entry.amount())
                .balanceBefore(entry.balanceBefore())
                .balanceAfter(entry.balanceAfter())
                .businessType(entry.businessType())
                .businessKey(entry.businessKey())
                .description(entry.description())
                .createTime(entry.createdAt())
                .build();
    }
}
