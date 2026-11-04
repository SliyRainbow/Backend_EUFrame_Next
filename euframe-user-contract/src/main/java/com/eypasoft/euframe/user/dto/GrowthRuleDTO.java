package com.eypasoft.euframe.user.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;

public final class GrowthRuleDTO {
    private GrowthRuleDTO() { }

    public record Level(
            @JsonSerialize(using = com.fasterxml.jackson.databind.ser.std.ToStringSerializer.class) Long id,
            @NotNull @Min(1) @Max(999) Integer level,
            @NotNull @Min(0) Integer minExp,
            @NotBlank @Size(max = 100) String name,
            @Size(max = 500) String icon,
            @Size(max = 4000) String privileges
    ) { }

    public record Task(
            @JsonSerialize(using = com.fasterxml.jackson.databind.ser.std.ToStringSerializer.class) Long id,
            @NotBlank @Size(max = 64) @Pattern(regexp = "^[A-Z0-9_]+$") String taskCode,
            @NotBlank @Size(max = 100) String name,
            @Size(max = 500) String description,
            @NotNull @Min(0) Integer expReward,
            @NotNull @Min(0) Integer pointsReward,
            @NotNull @Min(0) Integer dailyLimit,
            @NotBlank @Pattern(regexp = "^(DAILY|ONCE)$") String type,
            @NotNull Boolean isActive
    ) { }

    public record SignIn(
            @JsonSerialize(using = com.fasterxml.jackson.databind.ser.std.ToStringSerializer.class) Long id,
            @NotNull @Min(1) @Max(31) Integer dayNumber,
            @NotNull @Min(0) Integer rewardPoints,
            @NotNull @Min(0) Integer rewardExp,
            @Size(max = 4000) String extraReward,
            @NotNull Boolean isCycleEnd
    ) { }
}
